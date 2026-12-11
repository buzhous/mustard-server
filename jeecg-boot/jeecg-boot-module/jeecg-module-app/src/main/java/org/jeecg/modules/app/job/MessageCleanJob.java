package org.jeecg.modules.app.job;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.message.service.IAppMessageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 消息保留期清理任务，每日凌晨 3:30 执行：
 * 物理删除创建时间超过 90 天的消息（含 del_flag=1 的残留数据），见方案 2.5 规则 3
 */
@Slf4j
@Component
public class MessageCleanJob {

    @Autowired
    private IAppMessageService appMessageService;

    @Scheduled(cron = "0 30 3 * * ?")
    public void cleanExpiredMessages() {
        try {
            int count = appMessageService.cleanExpiredMessages();
            if (count > 0) {
                log.info("[消息清理] 本次清理超期消息 {} 条", count);
            }
        } catch (Exception e) {
            log.error("[消息清理] 执行失败", e);
        }
    }
}
