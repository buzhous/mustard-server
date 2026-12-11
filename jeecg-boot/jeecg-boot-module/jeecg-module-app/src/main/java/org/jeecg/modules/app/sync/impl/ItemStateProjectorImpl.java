package org.jeecg.modules.app.sync.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.ObjectUtil;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.bean.enums.ItemStatusEnum;
import org.jeecg.modules.app.bean.enums.SyncStatusEnum;
import org.jeecg.modules.app.bean.vo.inventory.ItemInventoryVO;
import org.jeecg.modules.app.bean.vo.item.ItemInfoCreateVO;
import org.jeecg.modules.app.entity.ItemInfo;
import org.jeecg.modules.app.entity.ItemSync;
import org.jeecg.modules.app.mip.MipWriteSupport;
import org.jeecg.modules.app.service.IItemInfoService;
import org.jeecg.modules.app.service.IItemUserInventoryService;
import org.jeecg.modules.app.service.ItemSearchIndexService;
import org.jeecg.modules.app.sync.core.bean.StationSnapshot;
import org.jeecg.modules.app.sync.core.spi.StateProjector;
import org.jeecg.modules.app.utils.FieldElementUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SPI1 状态投影实现：state payload（v1 行同构 JSON）→ info / inventory / 索引 / v1 兼容行
 * <p>
 * v1 兼容行维护是混跑期关键：v2 op 应用同步 upsert tbl_item_sync（status=NORMAL、
 * version+1、syncStatus=SUCCESS），v1 客户端经 v1 下载可见 v2 客户端的变更；
 * v1 客户端并发编辑 CAS 失败 → v1 固有「云端为准」语义收敛
 */
@Slf4j
@Service
public class ItemStateProjectorImpl implements StateProjector {

    @Lazy
    @Autowired
    private IItemInfoService itemInfoService;

    @Lazy
    @Autowired
    private IItemUserInventoryService itemUserInventoryService;

    @Lazy
    @Autowired
    private ItemSearchIndexService searchIndexService;

    @Lazy
    @Autowired
    private org.jeecg.modules.app.service.IItemSyncService itemSyncService;

    @Lazy
    @Autowired
    private org.jeecg.modules.ai.service.AiQueryCacheService queryCacheService;

    @Override
    public String projectPut(String itemId, String uid, String payloadJson, boolean isNewItem) {
        ItemSync snapshot = parseSnapshot(payloadJson);
        // MIP 写路径补级（服务端单点计算，幂等）：fields 追加 sensitivity
        snapshot.setFields(MipWriteSupport.enrich(snapshot.getFields()));

        String inventoryId = snapshot.getInventoryId();
        if (isNewItem) {
            // 新建链路：info 档案 + 库存行（v2 客户端无 makeSyncId，inventoryId 由服务端生成回填）
            ItemInfoCreateVO infoVO = toInfoCreateVO(snapshot, uid, itemId);
            infoVO.setStatus(ItemStatusEnum.NORMAL.getCode());
            itemInfoService.createItemInfo(infoVO);

            ItemInventoryVO invVO = FieldElementUtil.convertObject(snapshot, new ItemInventoryVO());
            invVO.setItemId(itemId);
            invVO.setUserId(uid);
            if (ObjectUtil.isEmpty(invVO.getQuantity())) {
                invVO.setQuantity(1);
            }
            itemUserInventoryService.createItemUserInventory(invVO);
            inventoryId = invVO.getId();
        } else {
            // 编辑/复活链路：info 档案更新（含 station 等下发字段）
            ItemInfoCreateVO infoVO = toInfoCreateVO(snapshot, uid, itemId);
            itemInfoService.updateItemInfo(infoVO);
            ItemInventoryVO invVO = FieldElementUtil.convertObject(snapshot, new ItemInventoryVO());
            invVO.setItemId(itemId);
            invVO.setUserId(uid);
            itemUserInventoryService.updateItemUserInventory(invVO);
            if (ObjectUtil.isEmpty(inventoryId)) {
                // 复活/快照缺 inventoryId：查现有库存行补齐
                org.jeecg.modules.app.entity.ItemUserInventory inv =
                        itemUserInventoryService.queryUserItem(uid, itemId);
                inventoryId = inv == null ? null : String.valueOf(inv.getId());
            }
        }

        // v1 兼容行 upsert（混跑期 v1 客户端可见性）
        upsertV1SyncRow(snapshot, uid, itemId, inventoryId);

        // 检索索引重建（信息变更/复活后快照重建）
        searchIndexService.rebuild(itemId);
        // 意图缓存写失效（口径同 v1 上传成功）
        queryCacheService.evictUid(uid);

        if (inventoryId != null && !inventoryId.equals(snapshot.getInventoryId())) {
            snapshot.setInventoryId(inventoryId);
            return JSON.toJSONString(snapshot);
        }
        return JSON.toJSONString(snapshot);
    }

    @Override
    public void projectTombstone(String itemId, String uid) {
        // v1 全量删除语义：sync 行销毁标记 + info 档案出库 + 索引清理（回收站快照独立存 recycle 表）
        markV1Destroyed(itemId, uid);
        itemInfoService.removeById(itemId);
        searchIndexService.rebuild(itemId);
        queryCacheService.evictUid(uid);
    }

    @Override
    public void projectDestroyed(String itemId, String uid) {
        markV1Destroyed(itemId, uid);
        itemInfoService.removeById(itemId);
        searchIndexService.rebuild(itemId);
        queryCacheService.evictUid(uid);
    }

    @Override
    public void projectQuantity(String itemId, String uid, int remainingQuantity) {
        // v1 部分销毁语义：sync 行与 info 档案数量同步（info 行未出库）
        org.jeecg.modules.app.entity.ItemSync v1 = itemSyncService.getItemSyncByItemIdAndUserId(itemId, uid);
        if (v1 != null) {
            org.jeecg.modules.app.entity.ItemSync update = new org.jeecg.modules.app.entity.ItemSync();
            update.setId(v1.getId());
            update.setQuantity(remainingQuantity);
            itemSyncService.updateById(update);
        }
        ItemInfo info = itemInfoService.getById(itemId);
        if (info != null) {
            info.setQuantity(remainingQuantity);
            itemInfoService.updateById(info);
        }
        queryCacheService.evictUid(uid);
    }

    @Override
    public Map<String, StationSnapshot> loadStationSnapshots(Collection<String> itemIds) {
        // 仅投影 3 列（口径同 v1 fillStationFromItemInfo，全量拉取避免大列传输）；
        // info 主键为 Long（v1 雪花语义），非数字 itemId（防御）跳过
        List<Long> infoIds = itemIds.stream()
                .map(this::safeParseLong)
                .filter(id -> id != null)
                .toList();
        if (infoIds.isEmpty()) {
            return Map.of();
        }
        List<ItemInfo> infos = itemInfoService.list(new LambdaQueryWrapper<ItemInfo>()
                .in(ItemInfo::getId, infoIds)
                .select(ItemInfo::getId, ItemInfo::getStationId, ItemInfo::getStationType));
        Map<String, StationSnapshot> result = new HashMap<>();
        for (ItemInfo info : infos) {
            result.put(String.valueOf(info.getId()),
                    new StationSnapshot(info.getStationId(), info.getStationType()));
        }
        return result;
    }

    private Long safeParseLong(String value) {
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private ItemSync parseSnapshot(String payloadJson) {
        ItemSync snapshot = JSON.parseObject(payloadJson, ItemSync.class);
        if (snapshot == null) {
            throw new IllegalArgumentException("invalid payload");
        }
        snapshot.setItemId(null); // 防伪造：itemId 以 state 主键为准
        return snapshot;
    }

    private ItemInfoCreateVO toInfoCreateVO(ItemSync snapshot, String uid, String itemId) {
        ItemInfoCreateVO vo = FieldElementUtil.convertObject(snapshot, new ItemInfoCreateVO());
        vo.setItemId(itemId);
        vo.setUserId(uid);
        // 字段名差异映射：快照 categoryId → info 档案 category（同语义）
        if (ObjectUtil.isEmpty(vo.getCategory())) {
            vo.setCategory(snapshot.getCategoryId());
        }
        // tbl_item_info.category 为 NOT NULL 且无默认值，快照缺分类时落空串兜底
        // （与存量数据口径一致），否则 INSERT 缺列报
        // "Field 'category' doesn't have a default value"，导致 v2 新建物品全量失败
        if (ObjectUtil.isEmpty(vo.getCategory())) {
            vo.setCategory("");
        }
        return vo;
    }

    private void upsertV1SyncRow(ItemSync snapshot, String uid, String itemId, String inventoryId) {
        ItemSync existing = itemSyncService.getItemSyncByItemIdAndUserId(itemId, uid);
        ItemSync row = existing == null ? new ItemSync() : existing;
        boolean isNewRow = existing == null;
        if (isNewRow) {
            row.setItemId(itemId);
            row.setUserId(uid);
            row.setStatus(ItemStatusEnum.NORMAL.getCode());
            row.setVersion(1);
        } else {
            row.setVersion(ObjectUtil.defaultIfNull(existing.getVersion(), 1) + 1);
        }
        row.setSyncStatus(SyncStatusEnum.SUCCESS.getCode());
        row.setLocalId(snapshot.getLocalId());
        row.setInventoryId(inventoryId);
        row.setCategoryId(ObjectUtil.isEmpty(snapshot.getCategoryId()) ? "" : snapshot.getCategoryId());
        row.setName(snapshot.getName());
        row.setIcon(snapshot.getIcon());
        row.setQuantity(snapshot.getQuantity());
        row.setLevel(snapshot.getLevel());
        row.setPrice(snapshot.getPrice());
        row.setDescription(snapshot.getDescription());
        row.setSort(snapshot.getSort());
        row.setFields(MipWriteSupport.enrich(snapshot.getFields()));
        row.setExtendData(snapshot.getExtendData());
        row.setAttributes(snapshot.getAttributes());
        row.setTags(snapshot.getTags());
        if (isNewRow) {
            itemSyncService.save(row);
        } else {
            itemSyncService.updateById(row);
        }
    }

    private void markV1Destroyed(String itemId, String uid) {
        ItemSync v1 = itemSyncService.getItemSyncByItemIdAndUserId(itemId, uid);
        if (v1 == null) {
            return;
        }
        v1.setStatus(SyncStatusEnum.DESTROYED.getCode());
        itemSyncService.updateById(v1);
    }
}
