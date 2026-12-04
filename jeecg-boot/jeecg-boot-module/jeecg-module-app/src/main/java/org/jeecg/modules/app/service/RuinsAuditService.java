package org.jeecg.modules.app.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 殷墟审核队列（生产端，app 模块）：
 * 丢弃成功 → 记录置审核池(audit_status=0) 由调用方落库 + ruinsId 入 Redis 队列（LPUSH）
 * 队列消费与自动审核（定时任务）在 admin 模块 RuinsAuditConsumeService——审核属系统后台功能
 */
@Slf4j
@Service
public class RuinsAuditService {

    /** 审核队列 key：LPUSH 入队 + RPOP 消费（FIFO），消费端见 admin 模块 RuinsAuditConsumeService */
    public static final String AUDIT_QUEUE_KEY = "ail:ruins:audit:queue";

    private final RedisTemplate redisTemplate;

    public RuinsAuditService(RedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * 丢弃入池后调用：将记录 id 入 Redis 审核队列（记录本身由调用方置 audit_status=0 落库）
     */
    public void enqueueAudit(Object ruinsId) {
        String id = String.valueOf(ruinsId);
        try {
            redisTemplate.opsForList().leftPush(AUDIT_QUEUE_KEY, id);
        } catch (Exception e) {
            // Redis 异常不阻断丢弃：记录停留审核池(0)，人工审核池可见，admin 兜底扫描会重试入队
            log.warn("殷墟审核入队失败 ruinsId={} err={}", id, e.getMessage());
        }
    }
}
