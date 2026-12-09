package org.jeecg.modules.app.sync.core.service;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.sync.core.Hlc;
import org.jeecg.modules.app.sync.core.entity.ItemState;
import org.jeecg.modules.app.sync.core.mapper.ItemStateMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

/**
 * 服务端业务动作写 state 门面（规格 2.5「服务端业务动作接入」）：
 * 业务 → sync 单向依赖，sync 不反向 import 业务。
 * <p>
 * 服务端 HLC：p = max(now, state.version_p)（同 p 则 l+1），d='server'——
 * 直写语义为无条件推进（服务端业务动作是权威写入，不做 HLC 裁决）。
 * <p>
 * 混跑期 v1 写路径接入点（M1-15 盘点清单）：
 * <ul>
 *   <li>v1 add/edit 成功 → {@link #putFromV1}</li>
 *   <li>v1 delete 进回收站成功 → {@link #tombstone}</li>
 *   <li>v1 destroy 入殷墟成功 / 回收站彻底删除 → {@link #destroyed}</li>
 *   <li>v1 回收站恢复成功 → {@link #putFromV1}（复活）</li>
 * </ul>
 */
@Slf4j
@Service
public class SyncStateWriter {

    @Autowired
    private ItemStateMapper stateMapper;

    /**
     * v1 add/edit（或回收站恢复）镜像：v1 行 JSON 直写 state 存活行
     *
     * @param payloadJson v1 行序列化 JSON（字段名与 tbl_item_sync 列一致）
     */
    @Transactional(rollbackFor = Exception.class)
    public void putFromV1(String itemId, String uid, String payloadJson) {
        upsert(itemId, uid, payloadJson, SyncOpApplier.STATUS_ALIVE);
    }

    /** v1 delete 进回收站镜像：state 墓碑（仅存活行可置墓碑，终态不动） */
    @Transactional(rollbackFor = Exception.class)
    public void tombstone(String itemId, String uid) {
        upsertStatus(itemId, uid, SyncOpApplier.STATUS_TOMBSTONED);
    }

    /** v1 destroy 入殷墟 / 回收站彻底删除镜像：state 销毁终态 */
    @Transactional(rollbackFor = Exception.class)
    public void destroyed(String itemId, String uid) {
        upsertStatus(itemId, uid, SyncOpApplier.STATUS_DESTROYED);
    }

    /**
     * 服务端直写（AI 建档等无 v1 行的场景）：payload 由调用方组装，status=存活
     */
    @Transactional(rollbackFor = Exception.class)
    public void putDirect(String itemId, String uid, String payloadJson) {
        upsert(itemId, uid, payloadJson, SyncOpApplier.STATUS_ALIVE);
    }

    /**
     * v1 部分销毁数量镜像：state 存活行 payload.quantity 同步 + 版本推进
     * （与 v2 destroy 部分扣减的 patchQuantity 口径一致）
     */
    @Transactional(rollbackFor = Exception.class)
    public void quantityFromV1(String itemId, String uid, int remainingQuantity) {
        ItemState state = stateMapper.selectById(itemId);
        if (state == null || !uid.equals(state.getUid())) {
            return;
        }
        try {
            com.alibaba.fastjson2.JSONObject obj = com.alibaba.fastjson2.JSON.parseObject(state.getPayload());
            if (obj != null) {
                obj.put("quantity", remainingQuantity);
                state.setPayload(obj.toJSONString());
            }
        } catch (Exception e) {
            log.warn("[sync-v2] quantity mirror payload patch failed: itemId={}", itemId, e);
        }
        Hlc next = nextServerHlc(state);
        state.setVersionP(next.getP());
        state.setVersionL(next.getL());
        state.setVersionD(next.getD());
        state.setUpdateTime(new Date());
        stateMapper.updateById(state);
    }

    private void upsert(String itemId, String uid, String payloadJson, int status) {
        ItemState state = stateMapper.selectById(itemId);
        Hlc next = nextServerHlc(state);
        if (state == null) {
            state = new ItemState();
            state.setItemId(itemId);
            state.setUid(uid);
            state.setPayload(payloadJson);
            state.setStatus(status);
            state.setUpdateTime(new Date());
            state.setVersionP(next.getP());
            state.setVersionL(next.getL());
            state.setVersionD(next.getD());
            stateMapper.insert(state);
        } else {
            // 归属防御：state 属其他用户时拒绝镜像（脏数据告警，不覆盖）
            if (!uid.equals(state.getUid())) {
                log.warn("[sync-v2] state uid mismatch, skip mirror: itemId={}, stateUid={}, expectUid={}",
                        itemId, state.getUid(), uid);
                return;
            }
            state.setPayload(payloadJson);
            state.setStatus(status);
            state.setUpdateTime(new Date());
            state.setVersionP(next.getP());
            state.setVersionL(next.getL());
            state.setVersionD(next.getD());
            stateMapper.updateById(state);
        }
    }

    /** 仅推进状态（payload 不动：delete/destroy 无新快照），不存在则跳过（镜像只服务已有物品） */
    private void upsertStatus(String itemId, String uid, int status) {
        ItemState state = stateMapper.selectById(itemId);
        if (state == null) {
            log.warn("[sync-v2] mirror status for missing state, skip: itemId={}, uid={}, status={}",
                    itemId, uid, status);
            return;
        }
        if (!uid.equals(state.getUid())) {
            log.warn("[sync-v2] state uid mismatch, skip mirror: itemId={}, stateUid={}, expectUid={}",
                    itemId, state.getUid(), uid);
            return;
        }
        if (state.getStatus() != null && state.getStatus() == status) {
            return; // 幂等：状态已一致
        }
        Hlc next = nextServerHlc(state);
        state.setStatus(status);
        state.setUpdateTime(new Date());
        state.setVersionP(next.getP());
        state.setVersionL(next.getL());
        state.setVersionD(next.getD());
        stateMapper.updateById(state);
    }

    /**
     * 服务端 HLC：p=max(now, 已有 version_p)（同 p 则 l+1），d='server'。
     * 保证同物品服务端直写版本严格递增（总序），不回退
     */
    private Hlc nextServerHlc(ItemState state) {
        long now = System.currentTimeMillis();
        if (state == null || state.getVersionP() == null) {
            return new Hlc(now, 0, Hlc.DEVICE_SERVER);
        }
        if (now > state.getVersionP()) {
            return new Hlc(now, 0, Hlc.DEVICE_SERVER);
        }
        return new Hlc(state.getVersionP(), state.getVersionL() + 1, Hlc.DEVICE_SERVER);
    }

    /** v1 行对象 → payload JSON（字段名 camelCase，与迁移脚本/客户端快照一致） */
    public static String toJsonPayload(Object v1Row) {
        return JSON.toJSONString(v1Row);
    }
}
