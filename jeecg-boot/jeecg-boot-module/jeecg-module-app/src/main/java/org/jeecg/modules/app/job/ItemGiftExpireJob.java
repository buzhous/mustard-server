package org.jeecg.modules.app.job;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.service.IItemGiftService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 赠送单过期退回兜底任务，每分钟执行：
 * 扫描待领取（0）/部分领取（1）且领取有效期（valid_end_time）已过期的赠送单 →
 * 置 4 已过期 + 剩余托管物标记 returnStatus=1（退回赠送人收件箱待收回）。
 * 与领取时懒校验（expireIfNeeded）双保险，保证退回及时进入赠送人收件箱
 */
@Slf4j
@Component
public class ItemGiftExpireJob {

    @Autowired
    private IItemGiftService itemGiftService;

    @Scheduled(cron = "0 * * * * ?")
    public void expireOverdueGifts() {
        try {
            int count = itemGiftService.expireOverdueGifts();
            if (count > 0) {
                log.info("[赠送过期] 本次翻转过期赠送单 {} 条（剩余托管标记退回待收回）", count);
            }
        } catch (Exception e) {
            log.error("[赠送过期] 执行失败", e);
        }
    }

}
