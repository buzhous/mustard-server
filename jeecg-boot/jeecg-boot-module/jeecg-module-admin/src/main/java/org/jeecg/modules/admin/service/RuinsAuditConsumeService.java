package org.jeecg.modules.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.bean.enums.RuinsAuditStatusEnum;
import org.jeecg.modules.app.entity.ItemRuins;
import org.jeecg.modules.app.mapper.ItemRuinsMapper;
import org.jeecg.modules.app.service.ISensitiveWordService;
import org.jeecg.modules.app.service.RuinsAuditService;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;

/**
 * 殷墟审核队列消费（系统后台审核功能，admin 模块）：
 * 定时消费 Redis 审核队列（LPUSH/RPOP FIFO，生产端在 app 模块 RuinsAuditService），
 * 每秒消费一批（最多 100 条）自动审核：
 *   未命中敏感词 → 自动过审(1)；命中/扫描异常 → 待人工审核(2)
 * 未审核(0)与命中(2)均属人工审核池，后台「人工审核」菜单可直接通过/拒绝（CAS 防覆盖）
 *
 * 自愈兜底：滞留审核池超 60s 的记录周期性重新入队（覆盖 Redis 丢失/重启场景）；
 * Redis 不可用时消费静默失败，记录停留审核池等待兜底扫描或人工处理。
 * 多实例部署：RPOP 原子性保证单条 id 只被一个实例弹出；sweep 用 CAS 抢占防重复入队。
 */
@Slf4j
@Service
public class RuinsAuditConsumeService {

    /** 每秒消费上限（条） */
    private static final int CONSUME_BATCH_SIZE = 100;

    /** 滞留兜底：审核池中 update_time 早于该阈值的记录重新入队 */
    private static final long STALE_PENDING_MS = 60_000L;
    /** 每轮兜底扫描上限 */
    private static final int SWEEP_LIMIT = 100;

    /** 命中词字段长度上限（与 audit_hit_words 列宽一致） */
    private static final int HIT_WORDS_MAX_LENGTH = 500;

    private final RedisTemplate redisTemplate;
    private final ItemRuinsMapper itemRuinsMapper;
    private final ISensitiveWordService sensitiveWordService;

    public RuinsAuditConsumeService(RedisTemplate redisTemplate,
                                    ItemRuinsMapper itemRuinsMapper,
                                    ISensitiveWordService sensitiveWordService) {
        this.redisTemplate = redisTemplate;
        this.itemRuinsMapper = itemRuinsMapper;
        this.sensitiveWordService = sensitiveWordService;
    }

    /**
     * 定时消费审核队列：每秒一批，每批最多 100 条，队列空即止。
     * 多实例部署：RPOP 原子性保证单条 id 只被一个实例弹出，无重复消费；
     * 整体吞吐 = 实例数 × 100条/s（扩容即扩吞吐）。
     */
    @Scheduled(fixedRate = 1000, initialDelay = 10_000)
    public void consumeAuditQueue() {
        for (int i = 0; i < CONSUME_BATCH_SIZE; i++) {
            Object id;
            try {
                id = redisTemplate.opsForList().rightPop(RuinsAuditService.AUDIT_QUEUE_KEY);
            } catch (Exception e) {
                // Redis 不可用：本批终止，下轮重试；审核池记录由人工审核池兜底
                log.warn("审核队列消费异常（本批终止） err={}", e.getMessage());
                return;
            }
            if (id == null) {
                return;
            }
            auditOne(String.valueOf(id));
        }
    }

    /**
     * 兜底自愈：周期性将滞留审核池超 60s 的记录重新入队（Redis 丢失/重启/入队失败场景）。
     * 多实例并发：CAS 抢占（仅 audit_status=0 且 update_time 仍早于阈值的记录可 touch 成功），
     * 抢占成功的唯一实例才入队，避免多实例重复入队；Redis 抖动导致 touch 后入队失败时，
     * 该记录 60s 后下轮再次捞回，自愈语义不变。
     */
    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void sweepStalePending() {
        List<ItemRuins> stale;
        Date staleThreshold = new Date(System.currentTimeMillis() - STALE_PENDING_MS);
        try {
            stale = itemRuinsMapper.selectList(new LambdaQueryWrapper<ItemRuins>()
                    .eq(ItemRuins::getAuditStatus, RuinsAuditStatusEnum.NOT_AUDITED.getCode())
                    .lt(ItemRuins::getUpdateTime, staleThreshold)
                    .last("LIMIT " + SWEEP_LIMIT));
        } catch (Exception e) {
            log.warn("审核池滞留扫描查询异常 err={}", e.getMessage());
            return;
        }
        for (ItemRuins item : stale) {
            // CAS 抢占：原子 touch update_time，多实例并发扫描时仅一个实例成功
            int claimed = itemRuinsMapper.update(null, new LambdaUpdateWrapper<ItemRuins>()
                    .eq(ItemRuins::getId, item.getId())
                    .eq(ItemRuins::getAuditStatus, RuinsAuditStatusEnum.NOT_AUDITED.getCode())
                    .lt(ItemRuins::getUpdateTime, staleThreshold)
                    .set(ItemRuins::getUpdateTime, new Date()));
            if (claimed == 0) {
                continue;
            }
            try {
                redisTemplate.opsForList().leftPush(RuinsAuditService.AUDIT_QUEUE_KEY, item.getId());
            } catch (Exception e) {
                // Redis 不可用：该记录本轮已 touch，60s 后下轮再次捞回
                return;
            }
        }
    }

    /**
     * 单条自动审核：仅当记录仍处于待审核(0)时生效（CAS，防覆盖人工审核结论）；
     * 未命中 → 自动过审(1)；命中/扫描异常 → 待人工审核(2)
     */
    private void auditOne(String ruinsId) {
        Integer target;
        String hitWords = null;
        try {
            ItemRuins ruins = itemRuinsMapper.selectById(ruinsId);
            if (ruins == null || ruins.getAuditStatus() == null
                    || ruins.getAuditStatus() != RuinsAuditStatusEnum.NOT_AUDITED.getCode()) {
                // 已被人工审核/记录不存在：重复入队幂等跳过
                return;
            }
            List<String> hits = sensitiveWordService.scanItem(ruins);
            if (hits.isEmpty()) {
                target = RuinsAuditStatusEnum.AUTO_PASS.getCode();
            } else {
                target = RuinsAuditStatusEnum.MANUAL_PENDING.getCode();
                hitWords = truncate(String.join(",", hits));
            }
        } catch (Exception e) {
            // 扫描异常保守转人工（CAS 仅 0→2，不覆盖人工结论）
            target = RuinsAuditStatusEnum.MANUAL_PENDING.getCode();
            log.warn("殷墟自动审核异常（转人工审核） ruinsId={} err={}", ruinsId, e.getMessage());
        }
        int rows = itemRuinsMapper.update(null, new LambdaUpdateWrapper<ItemRuins>()
                .eq(ItemRuins::getId, ruinsId)
                .eq(ItemRuins::getAuditStatus, RuinsAuditStatusEnum.NOT_AUDITED.getCode())
                .set(ItemRuins::getAuditStatus, target)
                .set(ItemRuins::getAuditHitWords, hitWords)
                .set(ItemRuins::getAuditTime, new Date()));
        if (rows == 0) {
            log.debug("殷墟审核跳过（已被人工处理） ruinsId={}", ruinsId);
        }
    }

    private String truncate(String text) {
        if (text == null || text.length() <= HIT_WORDS_MAX_LENGTH) {
            return text;
        }
        return text.substring(0, HIT_WORDS_MAX_LENGTH);
    }
}
