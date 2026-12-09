package org.jeecg.modules.app.sync.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.jeecg.modules.app.constant.StorageInConstant;
import org.jeecg.modules.app.entity.ItemStorageIn;
import org.jeecg.modules.app.mapper.ItemStorageInMapper;
import org.jeecg.modules.app.service.IItemGiftService;
import org.jeecg.modules.app.sync.core.spi.OpLockChecker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * SPI2 业务锁实现：口径与 v1 ItemSyncServiceImpl.isItemLocked 完全一致
 * （在途/待确认转入、移库单 + 托管中赠送锁）
 */
@Service
public class ItemOpLockCheckerImpl implements OpLockChecker {

    @Autowired
    private ItemStorageInMapper itemStorageInMapper;

    @Lazy
    @Autowired
    private IItemGiftService itemGiftService;

    @Override
    public boolean isItemLocked(String itemId) {
        if (itemId == null || itemId.isEmpty()) {
            return false;
        }
        Long count = itemStorageInMapper.selectCount(new LambdaQueryWrapper<ItemStorageIn>()
                .eq(ItemStorageIn::getItemId, itemId)
                .in(ItemStorageIn::getStatus, StorageInConstant.ACTIVE_STATUSES));
        if (count != null && count > 0) {
            return true;
        }
        // 托管赠送锁：物品存在托管中（待领取）指定赠送单期间不可编辑/删除（T7）
        return itemGiftService.hasDirectGiftLock(itemId);
    }
}
