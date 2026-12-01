package org.jeecg.modules.app.job;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.bean.enums.SyncStatusEnum;
import org.jeecg.modules.app.mapper.ItemSyncMapper;
import org.jeecg.modules.app.service.IItemRecycleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 回收站超期清理 + 软墓碑 GC，每天凌晨 3 点执行：
 * 1. 删除 30 天前未恢复的用户独立回收站记录（彻底删除，改为软墓碑内容清除）；
 * 2. 物理清理超过保留期（90 天）的软墓碑同步行（fields='[]'，广播使命已完成）
 */
@Slf4j
@Component
public class ItemRuinsCleanupJob {

    /** 软墓碑保留期（天）：内容已清除的销毁行到期物理出库 */
    private static final int PURGED_TOMBSTONE_RETAIN_DAYS = 90;

    @Autowired
    private IItemRecycleService itemRecycleService;

    @Autowired
    private ItemSyncMapper itemSyncMapper;

    @Scheduled(cron = "0 0 3 * * ?")
    public void cleanupExpiredRecycle() {
        try {
            int count = itemRecycleService.purgeExpiredRecycle();
            if (count > 0) {
                log.info("[回收站清理] 本次清理超期记录 {} 条", count);
            }
        } catch (Exception e) {
            log.error("[回收站清理] 执行失败", e);
        }
    }

    /**
     * 软墓碑 GC：彻底删除/超期清除产生的软墓碑（内容已清除，仅剩 id/status 广播载体）
     * 保留 90 天后物理出库；残余幽灵由客户端每日全量对账兜底
     */
    @Scheduled(cron = "0 10 3 * * ?")
    public void purgeAgedDestroyedSyncRows() {
        try {
            int count = itemSyncMapper.purgeAgedDestroyedRows(
                    SyncStatusEnum.DESTROYED.getCode(), PURGED_TOMBSTONE_RETAIN_DAYS);
            if (count > 0) {
                log.info("[墓碑GC] 物理清理超期软墓碑 {} 条（保留期 {} 天）",
                        count, PURGED_TOMBSTONE_RETAIN_DAYS);
            }
        } catch (Exception e) {
            log.error("[墓碑GC] 执行失败", e);
        }
    }

}
