package org.jeecg.modules.app.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.ObjectUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.bean.enums.ExceptionEnum;
import org.jeecg.modules.app.bean.enums.SyncStatusEnum;
import org.jeecg.modules.app.bean.exception.AppException;
import org.jeecg.modules.app.bean.vo.ruins.ItemRuinsListVO;
import org.jeecg.modules.app.constant.LockConstant;
import org.jeecg.modules.app.entity.ItemRecycle;
import org.jeecg.modules.app.entity.ItemSync;
import org.jeecg.modules.app.entity.ItemUserInventory;
import org.jeecg.modules.app.mapper.ItemRecycleMapper;
import org.jeecg.modules.app.mapper.ItemSyncMapper;
import org.jeecg.modules.app.mip.LineageService;
import org.jeecg.modules.app.mip.MipEventType;
import org.jeecg.modules.app.service.IItemRecycleService;
import org.jeecg.modules.app.service.IItemUserInventoryService;
import org.jeecg.modules.app.utils.FieldElementUtil;
import org.jeecg.boot.starter.lock.annotation.JLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 用户独立回收站实现：删除物品进入 tbl_item_recycle（与殷墟隔离），
 * 恢复=撤回删除（同步记录/库存复原），彻底删除=物理删除
 */
@Slf4j
@Service
public class ItemRecycleServiceImpl extends ServiceImpl<ItemRecycleMapper, ItemRecycle>
        implements IItemRecycleService {

    /**
     * 回收站保留天数：超期未恢复的删除记录由定时任务彻底清除
     */
    public static final int RECYCLE_KEEP_DAYS = 30;

    private static final int STATUS_IN = 0;
    private static final int STATUS_RESTORED = 2;

    @Autowired
    private ItemSyncMapper itemSyncMapper;

    @Autowired
    private IItemUserInventoryService itemUserInventoryService;

    @Autowired
    private LineageService lineageService;

    @Autowired
    private org.jeecg.modules.app.service.IItemInfoService itemInfoService;

    @Autowired
    private org.jeecg.modules.app.service.ItemSearchIndexService searchIndexService;

    /** 同步 v2 state 镜像写入（M1-15：v1 回收站写路径尾部追加） */
    @Autowired
    private org.jeecg.modules.app.sync.core.service.SyncStateWriter syncStateWriter;

    @Override
    public boolean dropToRecycle(ItemSync itemSync) {
        ItemRecycle recycle = BeanUtil.copyProperties(itemSync, ItemRecycle.class);
        // 每条删除独立成记录（不按物品累加），恢复时按记录数量回补
        recycle.setId(null);
        recycle.setStatus(STATUS_IN);
        recycle.setCreateTime(DateUtil.date());
        return this.save(recycle);
    }

    @Override
    public IPage<ItemRuinsListVO> queryMyRecyclePage(Integer page, Integer size, String userId) {
        // 本人删除、保留期内的记录，按删除时间倒序
        Date expireTime = DateUtil.offsetDay(DateUtil.date(), -RECYCLE_KEEP_DAYS);
        QueryWrapper<ItemRecycle> queryWrapper = new QueryWrapper<>();
        queryWrapper.lambda()
                .eq(ItemRecycle::getStatus, STATUS_IN)
                .eq(ItemRecycle::getUserId, userId)
                .ge(ItemRecycle::getCreateTime, expireTime)
                .orderByDesc(ItemRecycle::getCreateTime);
        Page<ItemRecycle> recyclePage = this.baseMapper.selectPage(new Page<>(page, size), queryWrapper);
        IPage<ItemRuinsListVO> iPageVO = new Page<>(recyclePage.getCurrent(), recyclePage.getSize(), recyclePage.getTotal());
        List<ItemRuinsListVO> voList = recyclePage.getRecords().stream()
                .map(r -> {
                    ItemRuinsListVO vo = FieldElementUtil.convertObject(r, new ItemRuinsListVO());
                    vo.setRuinsId(String.valueOf(r.getId()));
                    vo.setCategory(r.getCategoryId());
                    vo.setCreateTime(r.getCreateTime());
                    return vo;
                })
                .collect(Collectors.toList());
        iPageVO.setRecords(voList);
        return iPageVO;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @JLock(lockKey = "'" + LockConstant.ITEM_RECYCLE_LOCK + "' + #recycleId")
    public boolean restoreFromRecycle(String userId, String recycleId, String itemId) {
        ItemRecycle recycle = queryRecycleByRecycleId(recycleId, itemId);
        if (recycle == null || !userId.equals(recycle.getUserId())) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }
        if (recycle.getStatus() == null || recycle.getStatus() != STATUS_IN) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }
        // 恢复原物品同步记录与库存
        ItemSync exist = itemSyncMapper.selectOne(new QueryWrapper<ItemSync>().lambda()
                .eq(ItemSync::getLocalId, recycle.getLocalId())
                .eq(ItemSync::getUserId, userId)
                .eq(ItemSync::getItemId, recycle.getItemId())
                .last("limit 1"));
        if (exist != null) {
            int recycleQuantity = ObjectUtil.defaultIfNull(recycle.getQuantity(), 0);
            ItemSync update = new ItemSync();
            update.setId(exist.getId());
            update.setVersion(ObjectUtil.defaultIfNull(exist.getVersion(), 0) + 1);
            if (SyncStatusEnum.DESTROYED.getCode() == ObjectUtil.defaultIfNull(exist.getStatus(), -1)) {
                // 全量删除：恢复状态即可（删除时未扣库存与记录数量）
                update.setStatus(SyncStatusEnum.SUCCESS.getCode());
                itemSyncMapper.updateById(update);
                // info 档案行重建：删除时随 destroyItemCompletely 出库，而仓位等
                // 下发字段由 fillStationFromItemInfo 从 info 实时透传——不重建则
                // 恢复后物品卡片丢失仓位标签（且 info 上的档案数据永久缺失）。
                // 回收站快照（BeanUtil 拷贝时含全列）即删除前档案
                restoreItemInfoFromRecycle(recycle);
            } else {
                // 部分删除：同步记录与库存数量累加（info 行未出库，无需重建）
                update.setQuantity(ObjectUtil.defaultIfNull(exist.getQuantity(), 0) + recycleQuantity);
                itemSyncMapper.updateById(update);
                ItemUserInventory inventory = itemUserInventoryService.queryUserItem(userId, exist.getItemId());
                if (inventory != null) {
                    ItemUserInventory invUpdate = new ItemUserInventory();
                    invUpdate.setId(inventory.getId());
                    invUpdate.setQuantity(ObjectUtil.defaultIfNull(inventory.getQuantity(), 0) + recycleQuantity);
                    itemUserInventoryService.updateById(invUpdate);
                }
            }
        }
        // 回收站记录标记已恢复
        ItemRecycle restored = new ItemRecycle();
        restored.setId(recycle.getId());
        restored.setStatus(STATUS_RESTORED);
        restored.setUpdateTime(DateUtil.date());
        boolean restoredOk = this.updateById(restored);
        // 同步 v2 镜像（M1-15）：恢复 → state 存活行（编辑复活语义）
        if (exist != null) {
            syncStateWriter.putFromV1(exist.getItemId(), userId,
                    org.jeecg.modules.app.sync.core.service.SyncStateWriter.toJsonPayload(exist));
        } else {
            // v1 行缺失（异常窗口）：以回收站快照重建 state 存活行
            syncStateWriter.putFromV1(recycle.getItemId(), userId,
                    org.jeecg.modules.app.sync.core.service.SyncStateWriter.toJsonPayload(recycle));
        }
        // 检索索引快照恢复重建（同步行已复原）
        searchIndexService.rebuild(recycle.getItemId());
        return restoredOk;
    }

    /**
     * 用回收站快照重建 info 档案行（全量删除恢复专用）：
     * 快照即删除前的完整档案（BeanUtil 拷贝含 name/icon/fields/stationId 等），
     * 主键 itemId 与 info.id 同键。info 是仓位等下发字段与档案数据的真源，
     * 缺失会导致恢复后卡片仓位标签丢失、档案数据缺失
     */
    private void restoreItemInfoFromRecycle(ItemRecycle recycle) {
        String itemId = recycle.getItemId();
        Long infoId = Long.valueOf(itemId);
        org.jeecg.modules.app.entity.ItemInfo info = BeanUtil.copyProperties(recycle,
                org.jeecg.modules.app.entity.ItemInfo.class);
        info.setId(infoId);
        info.setStatus(SyncStatusEnum.SUCCESS.getCode());
        // 字段名差异映射：快照存 categoryId，info 档案列是 category（同语义均存类别ID）
        info.setCategory(recycle.getCategoryId());
        // createTime 快照值是删除时间而非物品创建时间，清空交由自动填充
        info.setCreateTime(null);
        info.setUpdateTime(null);
        org.jeecg.modules.app.entity.ItemInfo exist = itemInfoService.getById(infoId);
        if (exist == null) {
            itemInfoService.save(info);
        } else {
            // 已存在（理论上全量删除后不会存在，防御性回填快照列）
            itemInfoService.updateById(info);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @JLock(lockKey = "'" + LockConstant.ITEM_RECYCLE_LOCK + "' + #recycleId")
    public boolean purgeRecycle(String userId, String recycleId, String itemId) {
        ItemRecycle recycle = queryRecycleByRecycleId(recycleId, itemId);
        if (recycle == null || !userId.equals(recycle.getUserId())) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }
        if (recycle.getStatus() == null || recycle.getStatus() != STATUS_IN) {
            throw new AppException(ExceptionEnum.ITEM_NOT_EXIST);
        }
        this.baseMapper.deleteById(recycle.getId());
        // 软墓碑（隐私收敛 + 广播保留）：清除内容列保留 id/status，
        // needDeleteList 持续广播彻底删除事件，90 天 GC 后物理出库
        itemSyncMapper.markPurgedIfDestroyed(recycle.getLocalId(), userId,
                recycle.getItemId(), SyncStatusEnum.DESTROYED.getCode());
        // 同步 v2 镜像（M1-15）：彻底删除 → state 销毁终态
        syncStateWriter.destroyed(recycle.getItemId(), userId);
        // MIP 流转账本：彻底删除（账本终止事件；幂等键=回收站记录）
        appendPurgeLineage(recycle, LineageService.OPERATOR_USER);
        // 检索索引同步删除（DESTROYED 同步行已内容清除）
        searchIndexService.rebuild(recycle.getItemId());
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int purgeAllRecycle(String userId) {
        List<ItemRecycle> all = this.list(new QueryWrapper<ItemRecycle>().lambda()
                .eq(ItemRecycle::getUserId, userId)
                .eq(ItemRecycle::getStatus, STATUS_IN));
        int count = 0;
        for (ItemRecycle recycle : all) {
            this.baseMapper.deleteById(recycle.getId());
            // 软墓碑：清除内容保留广播载体（同 purgeRecycle）
            itemSyncMapper.markPurgedIfDestroyed(recycle.getLocalId(), userId,
                    recycle.getItemId(), SyncStatusEnum.DESTROYED.getCode());
            // 同步 v2 镜像（M1-15）：彻底删除 → state 销毁终态
            syncStateWriter.destroyed(recycle.getItemId(), userId);
            // MIP 流转账本：用户主动清空同样为 destroy 终止事件（operator=user）
            appendPurgeLineage(recycle, LineageService.OPERATOR_USER);
            // 检索索引同步删除
            searchIndexService.rebuild(recycle.getItemId());
            count++;
        }
        return count;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int purgeExpiredRecycle() {
        Date expireTime = DateUtil.offsetDay(DateUtil.date(), -RECYCLE_KEEP_DAYS);
        List<ItemRecycle> expired = this.list(new QueryWrapper<ItemRecycle>().lambda()
                .eq(ItemRecycle::getStatus, STATUS_IN)
                .lt(ItemRecycle::getCreateTime, expireTime));
        int count = 0;
        for (ItemRecycle recycle : expired) {
            this.baseMapper.deleteById(recycle.getId());
            // 软墓碑：恢复窗口已过（30 天），清除内容保留广播载体（同 purgeRecycle）
            itemSyncMapper.markPurgedIfDestroyed(recycle.getLocalId(), recycle.getUserId(),
                    recycle.getItemId(), SyncStatusEnum.DESTROYED.getCode());
            // 同步 v2 镜像（M1-15）：超期清除 → state 销毁终态
            syncStateWriter.destroyed(recycle.getItemId(), recycle.getUserId());
            // MIP 流转账本：超期自动清除同样为 destroy 终止事件（operator=system）
            appendPurgeLineage(recycle, LineageService.OPERATOR_SYSTEM);
            // 检索索引同步删除
            searchIndexService.rebuild(recycle.getItemId());
            count++;
        }
        return count;
    }

    /**
     * 彻底删除记账：destroy 为账本终止事件，其后该 local_id 不允许新事件（协议 5.2）
     */
    private void appendPurgeLineage(ItemRecycle recycle, String operator) {
        // localId 兜底：旧版 App 快照缺 localId 导致部分回收站行 local_id 为 NULL
        // （2026-12-10 线上事故），以 itemId 作为终止链键，保证历史行可清空
        String localId = ObjectUtil.defaultIfBlank(recycle.getLocalId(), recycle.getItemId());
        lineageService.append(new org.jeecg.modules.app.entity.ItemLineage()
                .setLocalId(localId)
                .setItemId(recycle.getItemId())
                .setEventType(MipEventType.DESTROY.getCode())
                .setFromUid(LineageService.hashUid(recycle.getUserId()))
                .setOperator(operator)
                .setQty(recycle.getQuantity())
                .setIdempotencyKey("destroy:" + recycle.getId()));
    }

    private ItemRecycle queryRecycleByRecycleId(String recycleId, String itemId) {
        QueryWrapper<ItemRecycle> queryWrapper = new QueryWrapper<>();
        queryWrapper.lambda()
                .eq(ItemRecycle::getId, recycleId)
                .eq(ObjectUtil.isNotEmpty(itemId), ItemRecycle::getItemId, itemId);
        queryWrapper.last("limit 1");
        return this.getOne(queryWrapper);
    }

}
