package org.jeecg.modules.app.sync.core.service;

import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSON;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.sync.core.Hlc;
import org.jeecg.modules.app.sync.core.bean.OpApplyResult;
import org.jeecg.modules.app.sync.core.bean.SyncOpDto;
import org.jeecg.modules.app.sync.core.entity.ItemOpLog;
import org.jeecg.modules.app.sync.core.entity.ItemState;
import org.jeecg.modules.app.sync.core.mapper.ItemOpLogMapper;
import org.jeecg.modules.app.sync.core.mapper.ItemStateMapper;
import org.jeecg.modules.app.sync.core.spi.OpLockChecker;
import org.jeecg.modules.app.sync.core.spi.StateEvents;
import org.jeecg.modules.app.sync.core.spi.StateEvents.DestroyOutcome;
import org.jeecg.modules.app.sync.core.spi.StateProjector;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

/**
 * 同步 v2 op 应用规则核心（规格 2.5）：
 * <ol>
 *   <li>同物品行锁串行化（selectByItemIdForUpdate）——并发 op / 业务动作直写在此排队</li>
 *   <li>opId 幂等：行锁后检查已存在日志 → 返回首次 result（重传不重复应用）</li>
 *   <li>归属校验：跨账号 rejected</li>
 *   <li>HLC 裁决：op.hlc &lt;= state.version → stale（同 HLC 比 device 字典序）</li>
 *   <li>业务锁检查：locked</li>
 *   <li>分支：put（新建/编辑/复活，销毁终态 rejected）/ delete（回收站墓碑，幂等收敛）/
 *       destroy（全量终态 / 部分扣减，终态 rejected）</li>
 *   <li>单条 op 独立事务：非整批原子，op 幂等可重放</li>
 * </ol>
 * 中途业务失败（如入池失败）抛异常回滚整个 op 事务，Controller 记 error，客户端保留重试
 */
@Slf4j
@Service
public class SyncOpApplier {

    public static final int STATUS_ALIVE = 0;
    public static final int STATUS_TOMBSTONED = 1;
    public static final int STATUS_DESTROYED = 2;

    /** put 快照体积上限（系统级数据量守卫，超限 rejected） */
    private static final int MAX_SNAPSHOT_LENGTH = 1024 * 1024;

    @Autowired
    private ItemStateMapper stateMapper;

    @Autowired
    private ItemOpLogMapper opLogMapper;

    @Autowired
    private OpLockChecker lockChecker;

    @Autowired
    private StateProjector projector;

    @Autowired
    private StateEvents stateEvents;

    /**
     * 应用单条 op（独立事务，Controller 逐条调用即逐条事务）
     */
    @Transactional(rollbackFor = Exception.class)
    public OpApplyResult apply(SyncOpDto op, String uid) {
        Hlc opHlc = op.toHlc();
        Date now = new Date();

        // 1. 行锁串行化（新物品无行可锁：同 opId 并发由 opLog PK 兜底，见末尾 insert 冲突）
        ItemState state = stateMapper.selectByItemIdForUpdate(op.getItemId());

        // 2. opId 幂等（行锁后检查：并发同 opId 在此串行，后者命中前者日志）
        ItemOpLog logged = opLogMapper.selectById(op.getOpId());
        if (logged != null) {
            return OpApplyResult.of(op.getOpId(), logged.getResult(), toHlcDto(currentHlc(state)), null);
        }

        // 3-5. 归属 / HLC / 业务锁 / 参数判定（均为无副作用分支，rejected 记日志不应用）
        String result;
        String reason = null;
        String type = op.getType();
        if (!SyncOpDto.TYPE_PUT.equals(type) && !SyncOpDto.TYPE_DELETE.equals(type)
                && !SyncOpDto.TYPE_DESTROY.equals(type)) {
            result = OpApplyResult.REJECTED;
            reason = "invalid-type";
        } else if (isAllZeroItemId(op.getItemId())) {
            // 全零/空 itemId（历史占位数据）：不作为物品全局主键，op 一律拒绝
            // （防 put 复活脏行；App 端配套迁移已将本地全零 remote_id 置回 ''）
            result = OpApplyResult.REJECTED;
            reason = "invalid-item-id";
        } else if (SyncOpDto.TYPE_PUT.equals(type) && (op.getSnapshot() == null || op.getSnapshot().isEmpty())) {
            result = OpApplyResult.REJECTED;
            reason = "missing-snapshot";
        } else if (SyncOpDto.TYPE_PUT.equals(type) && JSON.toJSONString(op.getSnapshot()).length() > MAX_SNAPSHOT_LENGTH) {
            result = OpApplyResult.REJECTED;
            reason = "payload-too-large";
        } else if (SyncOpDto.TYPE_DESTROY.equals(type) && op.getQuantity() != null && op.getQuantity() <= 0) {
            result = OpApplyResult.REJECTED;
            reason = "invalid-quantity";
        } else if (state != null && !uid.equals(state.getUid())) {
            result = OpApplyResult.REJECTED;
            reason = "cross-uid";
        } else if (state != null && Hlc.isStale(opHlc, currentHlc(state))) {
            result = OpApplyResult.STALE;
        } else if (lockChecker.isItemLocked(op.getItemId())) {
            result = OpApplyResult.LOCKED;
            reason = "item-locked";
        } else {
            result = dispatch(op, uid, state, opHlc, now);
            if (OpApplyResult.APPLIED.equals(result)) {
                // 新建路径下行锁读到的 state 为 null，重读拿到落库后的版本（同事务可见）
                ItemState after = stateMapper.selectById(op.getItemId());
                if (after != null) {
                    state = after;
                }
            }
        }

        // 6. 记录 op（幂等审计：applied/stale/locked/rejected 全量留痕）
        ItemOpLog logRow = new ItemOpLog();
        logRow.setOpId(op.getOpId());
        logRow.setItemId(op.getItemId());
        logRow.setUid(uid);
        logRow.setHlcP(opHlc.getP());
        logRow.setHlcL(opHlc.getL());
        logRow.setDeviceId(op.getDeviceId());
        logRow.setOpType(type);
        logRow.setQuantity(op.getQuantity());
        logRow.setResult(result);
        logRow.setCreateTime(now);
        opLogMapper.insert(logRow);

        return OpApplyResult.of(op.getOpId(), result, toHlcDto(currentHlc(state)), reason);
    }

    /** 全零/空 itemId（历史占位数据）：不作为物品全局主键，op 一律拒绝 */
    private boolean isAllZeroItemId(String itemId) {
        if (itemId == null) {
            return true;
        }
        String trimmed = itemId.trim();
        return trimmed.isEmpty() || trimmed.replace("0", "").isEmpty();
    }

    private String dispatch(SyncOpDto op, String uid, ItemState state, Hlc opHlc, Date now) {        String type = op.getType();
        if (state == null) {
            if (SyncOpDto.TYPE_PUT.equals(type)) {
                return applyPut(op, uid, null, opHlc, now);
            }
            // delete/destroy 对不存在的物品：幂等收敛（无物可删）
            return OpApplyResult.APPLIED;
        }
        if (state.getStatus() != null && state.getStatus() == STATUS_DESTROYED) {
            // put=防殷墟双归属（规格 S8）；delete/destroy=幂等收敛为已销毁（规格 S6）
            return OpApplyResult.REJECTED;
        }
        return switch (type) {
            case SyncOpDto.TYPE_PUT -> applyPut(op, uid, state, opHlc, now);
            case SyncOpDto.TYPE_DELETE -> applyDelete(op, uid, state, opHlc, now);
            case SyncOpDto.TYPE_DESTROY -> applyDestroy(op, uid, state, opHlc, now);
            default -> OpApplyResult.REJECTED;
        };
    }

    /**
     * put：新建 / 编辑 / 回收站复活（编辑复活）。销毁终态拦截已在 dispatch 前置
     */
    private String applyPut(SyncOpDto op, String uid, ItemState state, Hlc opHlc, Date now) {
        String payload = JSON.toJSONString(op.getSnapshot());
        if (state == null) {
            // 新建：projector 创建 info/inventory（生成 inventoryId 回填 payload）+ v1 兼容行
            payload = projector.projectPut(op.getItemId(), uid, payload, true);
            ItemState created = new ItemState();
            created.setItemId(op.getItemId());
            created.setUid(uid);
            created.setVersionP(opHlc.getP());
            created.setVersionL(opHlc.getL());
            created.setVersionD(opHlc.getD());
            created.setStatus(STATUS_ALIVE);
            created.setPayload(payload);
            created.setUpdateTime(now);
            stateMapper.insert(created);
            return OpApplyResult.APPLIED;
        }
        boolean wasTombstone = state.getStatus() != null && state.getStatus() == STATUS_TOMBSTONED;
        payload = projector.projectPut(op.getItemId(), uid, payload, false);
        state.setVersionP(opHlc.getP());
        state.setVersionL(opHlc.getL());
        state.setVersionD(opHlc.getD());
        state.setStatus(STATUS_ALIVE);
        state.setPayload(payload);
        state.setUpdateTime(now);
        stateMapper.updateById(state);
        if (wasTombstone) {
            // 编辑复活：清除在站回收站行 + MIP 复活账本
            stateEvents.clearRecycleOnRevive(op.getItemId(), uid);
            stateEvents.appendReviveLineage(op.getItemId(), uid, extractLocalId(payload),
                    opHlc.getP(), opHlc.getL());
        }
        return OpApplyResult.APPLIED;
    }

    /**
     * delete：进回收站墓碑（可复活）。已墓碑幂等收敛（不重复落回收站行）
     */
    private String applyDelete(SyncOpDto op, String uid, ItemState state, Hlc opHlc, Date now) {
        if (state.getStatus() != null && state.getStatus() == STATUS_TOMBSTONED) {
            return OpApplyResult.APPLIED;
        }
        // 失败抛异常回滚（与 v1 同语义：宁可 error 重试不可物品凭空消失）
        stateEvents.dropToRecycle(op.getItemId(), uid, state.getPayload());
        state.setVersionP(opHlc.getP());
        state.setVersionL(opHlc.getL());
        state.setVersionD(opHlc.getD());
        state.setStatus(STATUS_TOMBSTONED);
        state.setUpdateTime(now);
        stateMapper.updateById(state);
        projector.projectTombstone(op.getItemId(), uid);
        return OpApplyResult.APPLIED;
    }

    /**
     * destroy：部分数量=扣减+入池+账本；全量=销毁终态（不可复活）
     */
    private String applyDestroy(SyncOpDto op, String uid, ItemState state, Hlc opHlc, Date now) {
        DestroyOutcome outcome = stateEvents.destroy(op.getItemId(), uid, state.getPayload(),
                op.getQuantity(), op.getLatitude(), op.getLongitude(), opHlc.getP(), opHlc.getL());
        if (outcome.isFull()) {
            state.setVersionP(opHlc.getP());
            state.setVersionL(opHlc.getL());
            state.setVersionD(opHlc.getD());
            state.setStatus(STATUS_DESTROYED);
            state.setUpdateTime(now);
            stateMapper.updateById(state);
            projector.projectDestroyed(op.getItemId(), uid);
        } else {
            int remaining = outcome.getRemainingQuantity();
            state.setVersionP(opHlc.getP());
            state.setVersionL(opHlc.getL());
            state.setVersionD(opHlc.getD());
            state.setPayload(patchQuantity(state.getPayload(), remaining));
            state.setUpdateTime(now);
            stateMapper.updateById(state);
            projector.projectQuantity(op.getItemId(), uid, remaining);
        }
        return OpApplyResult.APPLIED;
    }

    private Hlc currentHlc(ItemState state) {
        if (state == null || state.getVersionP() == null) {
            return Hlc.zero();
        }
        return new Hlc(state.getVersionP(), state.getVersionL(), state.getVersionD());
    }

    private SyncOpDto.HlcDto toHlcDto(Hlc hlc) {
        SyncOpDto.HlcDto dto = new SyncOpDto.HlcDto();
        dto.setP(hlc.getP());
        dto.setL(hlc.getL());
        dto.setD(hlc.getD());
        return dto;
    }

    private String extractLocalId(String payloadJson) {
        try {
            JSONObject obj = JSON.parseObject(payloadJson);
            return obj == null ? null : obj.getString("localId");
        } catch (Exception e) {
            return null;
        }
    }

    private String patchQuantity(String payloadJson, int quantity) {
        try {
            JSONObject obj = JSON.parseObject(payloadJson);
            if (obj == null) {
                return payloadJson;
            }
            obj.put("quantity", quantity);
            return obj.toJSONString();
        } catch (Exception e) {
            return payloadJson;
        }
    }
}
