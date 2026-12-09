package org.jeecg.modules.app.controller.items;

import cn.hutool.core.util.ObjectUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.service.SyncRateLimitService;
import org.jeecg.modules.app.sync.core.bean.OpApplyResult;
import org.jeecg.modules.app.sync.core.bean.SyncChangesVo;
import org.jeecg.modules.app.sync.core.bean.SyncOpsV2Beans;
import org.jeecg.modules.app.sync.core.bean.SyncOpDto;
import org.jeecg.modules.app.sync.core.service.SyncChangesQuery;
import org.jeecg.modules.app.sync.core.service.SyncOpApplier;
import org.jeecg.modules.app.utils.AppAuthUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

/**
 * 物品同步 v2 接口（Op-Log + 整物品 HLC-LWW，规格 specs/item-sync-v2-spec.md）：
 * <ul>
 *   <li>POST /app/sync/v2/ops：批量 ≤50，逐条独立事务（非整批原子，op 幂等可重放），
 *       逐 op 返回 {opId, result, stateHlc, reason} + 顶层 serverTime</li>
 *   <li>GET /app/sync/v2/changes：state 增量，双游标分页 + tombstones + total + serverTime；
 *       forceFull 全量下发豁免节流；节流命中回带请求原游标（客户端不推进水位）</li>
 * </ul>
 * 与 v1（/app/queue/itemSync）并存，M3 收尾后下线 v1
 */
@Slf4j
@Tag(name = "物品同步v2")
@RestController
@RequestMapping("/app/sync/v2")
public class ItemSyncV2Controller {

    private static final int MAX_BATCH_OPS = 50;
    private static final int DEFAULT_PAGE_SIZE = 200;
    private static final int MAX_PAGE_SIZE = 500;

    @Autowired
    private SyncOpApplier syncOpApplier;

    @Autowired
    private SyncChangesQuery syncChangesQuery;

    @Autowired
    private SyncRateLimitService syncRateLimitService;

    @Operation(summary = "v2 批量上传 op")
    @PostMapping("/ops")
    public Result<SyncOpsV2Beans.OpsRsp> syncOps(@RequestBody SyncOpsV2Beans.OpsReq req) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        if (req == null || ObjectUtil.isEmpty(req.getOps())) {
            return Result.error("ops 不能为空");
        }
        if (req.getOps().size() > MAX_BATCH_OPS) {
            return Result.error("单批 ops 超限（≤" + MAX_BATCH_OPS + "）");
        }
        syncRateLimitService.checkLimit(loginUser.getId());

        List<OpApplyResult> results = new ArrayList<>();
        for (SyncOpDto op : req.getOps()) {
            // uid 以登录态回填（客户端不可伪造归属）
            op.setUid(loginUser.getId());
            try {
                // 逐条独立事务：apply 为 @Transactional bean 方法，循环调用即逐条事务；
                // 异常不中断整批（其余 op 正常应用，本条记 error 由客户端重试）
                results.add(syncOpApplier.apply(op, loginUser.getId()));
            } catch (Exception e) {
                log.error("[sync-v2] op apply error, opId={}, itemId={}", op.getOpId(), op.getItemId(), e);
                results.add(OpApplyResult.of(op.getOpId(), OpApplyResult.ERROR, null,
                        "system-error"));
            }
        }
        return Result.OK(new SyncOpsV2Beans.OpsRsp()
                .setResults(results)
                .setServerTime(System.currentTimeMillis()));
    }

    @Operation(summary = "v2 增量拉取")
    @GetMapping("/changes")
    public Result<SyncChangesVo> changes(@RequestParam(required = false) Long cursorTime,
                                         @RequestParam(required = false) String cursorId,
                                         @RequestParam(required = false, defaultValue = "200") Integer pageSize,
                                         @RequestParam(required = false, defaultValue = "false") Boolean forceFull) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        int effectivePageSize = pageSize == null ? DEFAULT_PAGE_SIZE
                : Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        boolean full = Boolean.TRUE.equals(forceFull);

        // 基础防刷节流（沿用 v1 10s 窗口，forceFull 豁免）：命中时空增量回带请求原游标——
        // 客户端水位只在「完整拉完一页且 serverTime 有效」时推进，原游标回带保证不漏变更
        if (!full && !syncRateLimitService.checkPullInterval(loginUser.getId())) {
            SyncChangesVo empty = new SyncChangesVo()
                    .setHasMore(false)
                    .setCursorTime(cursorTime)
                    .setCursorId(cursorId)
                    .setServerTime(cursorTime);
            return Result.OK(empty);
        }
        return Result.OK(syncChangesQuery.query(loginUser.getId(), cursorTime, cursorId, effectivePageSize));
    }
}
