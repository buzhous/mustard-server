package org.jeecg.modules.app.message.listener;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.message.event.AppMessageEvent;
import org.jeecg.modules.app.message.service.IAppMessageService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 消息事件监听：主事务提交后（AFTER_COMMIT）异步落库 + 推送。
 * - 业务主事务回滚 → 事件不触发 → 不产生消息；
 * - 项目未全局开启 @EnableAsync（避免影响原生行为），使用模块内专用线程池异步消费；
 * - 异常全部内部捕获，消息失败不影响主业务。
 */
@Slf4j
@Component
public class AppMessageEventListener {

    private final ExecutorService executor = Executors.newFixedThreadPool(2, new ThreadFactory() {
        private final AtomicInteger seq = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable r) {
            Thread thread = new Thread(r, "app-message-worker-" + seq.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        }
    });

    @Autowired
    private IAppMessageService appMessageService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAppMessageEvent(AppMessageEvent event) {
        executor.submit(() -> {
            try {
                appMessageService.send(event);
            } catch (Exception e) {
                // 消息失败不影响主业务
                log.error("[消息通知] 处理失败: msgType={} bizType={} bizId={} userId={}",
                        event.getMsgType(), event.getBizType(), event.getBizId(), event.getUserId(), e);
            }
        });
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }
}
