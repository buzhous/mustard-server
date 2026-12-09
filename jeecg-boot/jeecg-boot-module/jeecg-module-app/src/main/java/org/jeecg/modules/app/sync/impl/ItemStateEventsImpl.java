package org.jeecg.modules.app.sync.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.ObjectUtil;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.entity.ItemLineage;
import org.jeecg.modules.app.entity.ItemRecycle;
import org.jeecg.modules.app.entity.ItemSync;
import org.jeecg.modules.app.entity.ItemUserInventory;
import org.jeecg.modules.app.mip.LineageService;
import org.jeecg.modules.app.mip.MipEventType;
import org.jeecg.modules.app.service.IItemRecycleService;
import org.jeecg.modules.app.service.IItemRuinsService;
import org.jeecg.modules.app.service.IItemUserInventoryService;
import org.jeecg.modules.app.sync.core.spi.StateEvents;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * SPI3 状态事件实现：回收站 / 殷墟 / MIP 账本（复用 v1 业务服务）
 */
@Slf4j
@Service
public class ItemStateEventsImpl implements StateEvents {

    private static final int RECYCLE_STATUS_IN = 0;
    private static final int RECYCLE_STATUS_RESTORED = 2;

    @Lazy
    @Autowired
    private IItemRecycleService itemRecycleService;

    @Lazy
    @Autowired
    private IItemRuinsService itemRuinsService;

    @Lazy
    @Autowired
    private IItemUserInventoryService itemUserInventoryService;

    @Lazy
    @Autowired
    private LineageService lineageService;

    @Override
    public boolean dropToRecycle(String itemId, String uid, String payloadJson) {
        // 回收站快照 = 删除前档案（BeanUtil 拷贝含全列，口径同 v1 dropToRecycle）
        ItemSync snapshot = JSON.parseObject(payloadJson, ItemSync.class);
        if (snapshot == null) {
            throw new IllegalArgumentException("invalid payload");
        }
        snapshot.setItemId(itemId);
        snapshot.setUserId(uid);
        snapshot.setQuantity(ObjectUtil.defaultIfNull(snapshot.getQuantity(), 0));
        return itemRecycleService.dropToRecycle(snapshot);
    }

    @Override
    public DestroyOutcome destroy(String itemId, String uid, String payloadJson, Integer quantity,
                                  BigDecimal latitude, BigDecimal longitude, long hlcP, int hlcL) {
        ItemSync snapshot = JSON.parseObject(payloadJson, ItemSync.class);
        if (snapshot == null) {
            throw new IllegalArgumentException("invalid payload");
        }
        snapshot.setItemId(itemId);
        snapshot.setUserId(uid);

        ItemUserInventory inventory = itemUserInventoryService.queryUserItem(uid, itemId);
        int inventoryQuantity = inventory == null ? 0
                : ObjectUtil.defaultIfNull(inventory.getQuantity(), 0);
        int destroyQuantity = quantity == null ? inventoryQuantity : Math.min(quantity, inventoryQuantity);

        if (inventoryQuantity == 0 || destroyQuantity >= inventoryQuantity) {
            // 全量销毁：殷墟入池 + 账本（status=2 由 applier 落 state，投影出库由 projector 处理）
            boolean ok = itemRuinsService.dropToRuins(snapshot, latitude, longitude);
            if (!ok) {
                // 与 v1 同语义：入池失败回滚整体事务，客户端 error 重试
                throw new IllegalStateException("ruins drop failed");
            }
            appendDestroyLineage(snapshot, null, MipEventType.RUINS_DROP, hlcP, hlcL);
            return DestroyOutcome.full();
        }
        // 部分扣减：原子扣库存（不足时事务回滚）→ 入池 + 账本
        int rows = itemUserInventoryService.decreaseQuantityIfEnough(inventory.getId(), destroyQuantity);
        if (rows == 0) {
            throw new IllegalStateException("insufficient quantity");
        }
        ItemSync part = new ItemSync();
        BeanUtil.copyProperties(snapshot, part);
        part.setQuantity(destroyQuantity);
        boolean ok = itemRuinsService.dropToRuins(part, latitude, longitude);
        if (!ok) {
            throw new IllegalStateException("ruins drop failed");
        }
        appendDestroyLineage(snapshot, destroyQuantity, MipEventType.RUINS_DROP, hlcP, hlcL);
        return DestroyOutcome.partial(inventoryQuantity - destroyQuantity);
    }

    @Override
    public void clearRecycleOnRevive(String itemId, String uid) {
        // 编辑复活：该物品全部在站回收站行置「已恢复」（口径同 v1 restoreFromRecycle）
        itemRecycleService.update(new LambdaUpdateWrapper<ItemRecycle>()
                .eq(ItemRecycle::getItemId, itemId)
                .eq(ItemRecycle::getUserId, uid)
                .eq(ItemRecycle::getStatus, RECYCLE_STATUS_IN)
                .set(ItemRecycle::getStatus, RECYCLE_STATUS_RESTORED)
                .set(ItemRecycle::getUpdateTime, new java.util.Date()));
    }

    @Override
    public void appendReviveLineage(String itemId, String uid, String localId, long hlcP, int hlcL) {
        // 幂等键含 op HLC：重传 op（幂等返回首次结果）不会重复记账
        lineageService.append(new ItemLineage()
                .setLocalId(localId)
                .setItemId(itemId)
                .setEventType(MipEventType.REVIVE.getCode())
                .setFromUid(LineageService.hashUid(uid))
                .setOperator(LineageService.OPERATOR_USER)
                .setIdempotencyKey(MipEventType.REVIVE.getCode() + ":" + itemId + ":" + hlcP + ":" + hlcL));
    }

    /** 事件摘要仅标识信息（协议 5.3），幂等键=类型:itemId:hlc（区分 v1 的 syncId+version 键） */
    private void appendDestroyLineage(ItemSync snapshot, Integer qty, MipEventType type,
                                      long hlcP, int hlcL) {
        lineageService.append(new ItemLineage()
                .setLocalId(snapshot.getLocalId())
                .setItemId(snapshot.getItemId())
                .setEventType(type.getCode())
                .setFromUid(LineageService.hashUid(snapshot.getUserId()))
                .setOperator(LineageService.OPERATOR_USER)
                .setQty(qty)
                .setIdempotencyKey(type.getCode() + ":v2:" + snapshot.getItemId()
                        + ":" + hlcP + ":" + hlcL));
    }
}
