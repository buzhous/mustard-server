package org.jeecg.modules.app.controller.items;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.system.base.controller.JeecgController;
import org.jeecg.common.system.query.QueryGenerator;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.enums.SyncOpsEnum;
import org.jeecg.modules.app.bean.enums.SyncStatusEnum;
import org.jeecg.modules.app.bean.vo.queue.*;
import org.jeecg.modules.app.entity.ItemSync;
import org.jeecg.modules.app.entity.user.AppUser;
import org.jeecg.modules.app.service.IItemSyncService;
import org.jeecg.modules.app.service.SyncRateLimitService;
import org.jeecg.modules.app.utils.AppAuthUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;


@Slf4j
@Tag(name = "物品同步")
@RestController
@RequestMapping("/app/queue/itemSync")
public class ItemSyncController extends JeecgController<ItemSync, IItemSyncService> {

    @Autowired
    private IItemSyncService itemSyncService;

    @Autowired
    private SyncRateLimitService syncRateLimitService;

    @Operation(summary = "同步队列列表-全量")
    @GetMapping(value = "/listAll")
    public Result<IPage<ItemSyncListVO>> listAll(HttpServletRequest req) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        // TODO 安全检测
        // ...
        QueryWrapper<ItemSync> queryWrapper = QueryGenerator.initQueryWrapper(new ItemSync(), req.getParameterMap());
        Page<ItemSync> page = new Page<>(1, 99999);
        // 查询未同步列表
        queryWrapper.lambda().eq(ItemSync::getUserId, loginUser.getId());
        queryWrapper.lambda().in(ItemSync::getSyncStatus,
                SyncStatusEnum.UNSYNCED.getCode(), SyncStatusEnum.SUCCESS.getCode());
        IPage<ItemSync> pageList = itemSyncService.page(page, queryWrapper);

        IPage<ItemSyncListVO> pageListVO = new Page<>(1, 99999);
        List<ItemSyncListVO> listVO = BeanUtil.copyToList(pageList.getRecords(), ItemSyncListVO.class);
        pageListVO.setRecords(listVO);
        pageListVO.setTotal(pageList.getTotal());
        pageListVO.setCurrent(pageList.getCurrent());
        pageListVO.setSize(pageList.getSize());

        return Result.OK(pageListVO);
    }

    @Operation(summary = "同步队列列表")
    @GetMapping(value = "/list")
    public Result<IPage<ItemSyncListVO>> queryPageList(HttpServletRequest req) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }

        QueryWrapper<ItemSync> queryWrapper = QueryGenerator.initQueryWrapper(new ItemSync(), req.getParameterMap());
        Page<ItemSync> page = new Page<>(1, 99999);
        // 查询未同步列表
        queryWrapper.lambda().eq(ItemSync::getUserId, loginUser.getId());
        queryWrapper.lambda().eq(ItemSync::getSyncStatus, SyncStatusEnum.UNSYNCED.getCode());
        IPage<ItemSync> pageList = itemSyncService.page(page, queryWrapper);

        IPage<ItemSyncListVO> pageListVO = new Page<>(1, 99999);
        List<ItemSyncListVO> listVO = BeanUtil.copyToList(pageList.getRecords(), ItemSyncListVO.class);
        pageListVO.setRecords(listVO);
        pageListVO.setTotal(pageList.getTotal());
        pageListVO.setCurrent(pageList.getCurrent());
        pageListVO.setSize(pageList.getSize());

        return Result.OK(pageListVO);
    }

    @Operation(summary = "生成同步ID")
    @PostMapping("/makeSyncId")
    public Result<?> makeSyncId(@RequestBody MakeSyncIdReqVO syncReqVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        syncReqVO.setUserId(loginUser.getId());
        ItemSync itemSync = itemSyncService.makeSyncId(syncReqVO);
        return Result.OK(BeanUtil.copyProperties(itemSync, MakeSyncIdRspVO.class));
    }

    @Operation(summary = "同步上传")
    @PostMapping("/upload")
    public Result<ItemSyncRspVO> syncUpload(@RequestBody ItemSyncReqVO syncReqVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        if (StrUtil.isEmpty(syncReqVO.getSyncOps())) {
            return Result.error(ExceptionEnum.REQUEST_PARAM_ERROR.getMsg());
        }
        syncRateLimitService.checkLimit(loginUser.getId());
        // 设置用户ID
        syncReqVO.setUserId(loginUser.getId());
        boolean result = false;
        switch (SyncOpsEnum.fromCode(syncReqVO.getSyncOps())) {
            case ADD:
                result = itemSyncService.syncUploadAdd(syncReqVO);
                if (!result) {
                    return Result.error("同步新增失败！");
                }
                break;
            case EDIT:
                result = itemSyncService.syncUploadEdit(syncReqVO);
                if (!result) {
                    return Result.error("同步修改失败！");
                }
                break;
            case DESTROY:
                result = itemSyncService.syncDestroy(syncReqVO);
                if (!result) {
                    return Result.error("同步销毁失败！");
                }
                break;
            case DELETE:
                result = itemSyncService.syncDelete(syncReqVO);
                if (!result) {
                    return Result.error("同步删除失败！");
                }
                break;
            default:
                return Result.error("错误的操作类型！");
        }
        ItemSyncRspVO rspVO = new ItemSyncRspVO();
        rspVO.setLocalId(syncReqVO.getLocalId());
        rspVO.setItemId(syncReqVO.getItemId());
        rspVO.setInventoryId(syncReqVO.getInventoryId());
        rspVO.setSyncStatus(syncReqVO.getSyncStatus());
        rspVO.setVersion(syncReqVO.getVersion());
        return Result.OK(rspVO);
    }

    @Operation(summary = "同步销毁")
    @PostMapping("/destroy")
    public Result<ItemSyncRspVO> syncDestroy(@RequestBody ItemSyncReqVO syncReqVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        // 新口径：销毁/删除以 itemId 定位，localId 不再必填（仅 add 首传关联使用）
        if (StrUtil.isEmpty(syncReqVO.getItemId())) {
            return Result.error(ExceptionEnum.REQUEST_PARAM_ERROR.getMsg());
        }
        // 设置用户ID
        syncReqVO.setUserId(loginUser.getId());
        boolean result = itemSyncService.syncDestroy(syncReqVO);
        if (!result) {
            return Result.error("同步销毁失败！");
        }
        ItemSyncRspVO rspVO = new ItemSyncRspVO();
        rspVO.setLocalId(syncReqVO.getLocalId());
        rspVO.setItemId(syncReqVO.getItemId());
        rspVO.setSyncStatus(syncReqVO.getSyncStatus());
        rspVO.setVersion(syncReqVO.getVersion());
        return Result.OK(rspVO);
    }

    @Operation(summary = "同步下载（单个）")
    @PostMapping("/download")
    public Result<ItemSyncDownloadRspVO> syncDownload(@RequestBody ItemSyncDownloadReqVO syncVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        syncVO.setUserId(loginUser.getId());
        ItemSyncDownloadRspVO downloadRspVO = itemSyncService.syncDownload(syncVO);
        return Result.OK(downloadRspVO);
    }

    @Operation(summary = "物品摘要对账（两阶段轻量对账第一阶段）")
    @GetMapping("/digest")
    public Result<ItemSyncDigestRspVO> syncDigest(@RequestParam(required = false) Integer pageNo,
                                                  @RequestParam(defaultValue = "500") Integer pageSize) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        // 摘要为幂等轻量读（无 fields 等重字段），不做 10s 拉取节流：
        // 对账语义明确要求每次启动获取全量摘要，客户端据判定结果决定是否拉明细
        ItemSyncDigestRspVO digestRspVO = itemSyncService.syncDigest(loginUser.getId(), pageNo, pageSize);
        return Result.OK(digestRspVO);
    }

    @Operation(summary = "无账本履历数据清扫（账本校对：直插数据移入回收站）")
    @PostMapping("/sweepNoLedger")
    public Result<List<String>> sweepNoLedger() {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        return Result.OK(itemSyncService.sweepNoLedger(loginUser.getId()));
    }

    @Operation(summary = "增量同步下载（基于时间戳）")
    @PostMapping("/download/incremental")
    public Result<ItemSyncDownloadIncrementalRspVO> syncDownloadIncremental(@RequestBody ItemSyncDownloadReqVO syncVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        syncRateLimitService.checkLimit(loginUser.getId());
        // L4 节流（P2-8）：10s 窗口内且服务端无更新 → 静默空增量（客户端按空结果推进水位，不重试）。
        // 空响应必须回带 total：节流键按 userId 共享，多端场景新端首拉会被其他设备的拉取节奏
        // 锁入静默空（如 6s tick 的模拟器锁住真机首拉），客户端靠 total≠本地数 触发全量重拉自愈。
        // forceFull 豁免：对账/自愈触发的全量重拉（lastSyncTime=0）语义明确要求完整数据，
        // 立即放行——替代旧版客户端「等待 11s 再重试」的绕窗补丁
        if (!Boolean.TRUE.equals(syncVO.getForceFull())
                && !syncRateLimitService.checkPullInterval(loginUser.getId())) {
            // 静默空响应的 serverTime 必须回传客户端原水位（lastSyncTime）而非当前时刻：
            // 若回传当前时刻，客户端会推进水位越过「本次节流窗口内写入的变更」
            // （如 10s 窗口内另一端删除产生的墓碑），这些变更将永久漏拉，只能等
            // total 漂移自愈或启动对账兜底。回传原水位则下次放行拉取必然补齐窗口内变更
            ItemSyncDownloadIncrementalRspVO empty = new ItemSyncDownloadIncrementalRspVO()
                    .setServerTime(syncVO.getLastSyncTime() == null ? 0L : syncVO.getLastSyncTime())
                    .setTotalCount(0)
                    .setTotal(itemSyncService.countUserSyncRows(loginUser.getId()))
                    .setHasMore(false);
            return Result.OK(empty);
        }
        syncVO.setUserId(loginUser.getId());
        ItemSyncDownloadIncrementalRspVO downloadRspVO = itemSyncService.syncDownloadIncremental(syncVO);
        return Result.OK(downloadRspVO);
    }

    @Operation(summary = "批量同步上传")
    @PostMapping("/batch/upload")
    public Result<BatchItemSyncRspVO> batchSyncUpload(@RequestBody BatchItemSyncReqVO batchVO) {
        AppUser loginUser = AppAuthUtil.getUserInfo();
        if (ObjectUtil.isEmpty(loginUser)) {
            return Result.error(ExceptionEnum.USER_INFO_NOT_EXIST.getMsg());
        }
        syncRateLimitService.checkLimit(loginUser.getId());
        // 批量协议：操作类型在 item 级 syncOps（add/edit/destroy/delete 可混合），非法值由服务层进 failList
        if (ObjectUtil.isEmpty(batchVO.getItems())) {
            return Result.error("物品列表不能为空");
        }

        for (ItemSyncReqVO itemVO : batchVO.getItems()) {
            itemVO.setUserId(loginUser.getId());
        }

        BatchItemSyncRspVO result = itemSyncService.batchSyncUpload(batchVO);
        return Result.OK(result);
    }

}
