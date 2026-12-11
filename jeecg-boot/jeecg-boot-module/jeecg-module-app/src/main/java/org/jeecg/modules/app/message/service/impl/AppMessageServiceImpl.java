package org.jeecg.modules.app.message.service.impl;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.message.bean.JPushResult;
import org.jeecg.modules.app.message.constant.MessageConstants;
import org.jeecg.modules.app.message.entity.AppMessageEntity;
import org.jeecg.modules.app.message.event.AppMessageEvent;
import org.jeecg.modules.app.message.mapper.AppMessageMapper;
import org.jeecg.modules.app.message.service.IAppMessageService;
import org.jeecg.modules.app.message.service.IJPushService;
import org.jeecg.modules.app.entity.UserConfig;
import org.jeecg.modules.app.service.IUserConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 消息中心实现：落库即展示（App 消息中心数据源），推送失败只记 push_status 不影响展示
 */
@Slf4j
@Service
public class AppMessageServiceImpl extends ServiceImpl<AppMessageMapper, AppMessageEntity> implements IAppMessageService {

    private static final int MAX_PAGE_SIZE = 50;

    @Autowired
    private IJPushService jPushService;

    @Autowired
    private IUserConfigService userConfigService;

    @Override
    public void send(AppMessageEvent event) {
        if (event == null || StrUtil.isBlank(event.getUserId()) || StrUtil.isBlank(event.getTitle())) {
            return;
        }
        // 幂等：biz_type + biz_id + user_id 已存在直接返回（DB 唯一键 uk_biz_event 兜底并发）
        if (existsBizEvent(event)) {
            log.info("[消息通知] 幂等跳过: bizType={} bizId={} userId={}",
                    event.getBizType(), event.getBizId(), event.getUserId());
            return;
        }
        AppMessageEntity message = new AppMessageEntity()
                .setUserId(event.getUserId())
                .setMsgType(StrUtil.blankToDefault(event.getMsgType(), MessageConstants.MSG_TYPE_SYSTEM))
                .setTitle(event.getTitle())
                .setContent(event.getContent())
                .setBizType(event.getBizType())
                .setBizId(event.getBizId())
                .setJumpRoute(event.getJumpRoute())
                .setReadFlag(0)
                .setPushFlag(0)
                .setDelFlag(0)
                .setCreateBy(messageCreateBy(event.getMsgType()))
                .setCreateTime(new Date());
        try {
            if (!this.save(message)) {
                return;
            }
        } catch (DuplicateKeyException e) {
            log.info("[消息通知] 并发幂等兜底(唯一键冲突): bizType={} bizId={} userId={}",
                    event.getBizType(), event.getBizId(), event.getUserId());
            return;
        }
        // 推送判断：总开关 + 分类开关，关闭则跳过推送（消息中心仍可见）
        if (!shouldPush(event.getUserId(), message.getMsgType())) {
            return;
        }
        JPushResult result = jPushService.pushAlias(event.getUserId(),
                StrUtil.blankToDefault(message.getContent(), message.getTitle()), null, buildExtras(event));
        updatePushResult(message.getId(), result);
    }

    @Override
    public void batchSend(List<AppMessageEvent> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        // 幂等过滤（bizType+bizId+userId）
        List<AppMessageEvent> toSave = events.stream()
                .filter(e -> e != null && StrUtil.isNotBlank(e.getUserId()) && StrUtil.isNotBlank(e.getTitle()))
                .filter(e -> !existsBizEvent(e))
                .collect(Collectors.toList());
        if (toSave.isEmpty()) {
            return;
        }
        List<AppMessageEntity> messages = toSave.stream()
                .map(event -> new AppMessageEntity()
                        .setUserId(event.getUserId())
                        .setMsgType(StrUtil.blankToDefault(event.getMsgType(), MessageConstants.MSG_TYPE_SYSTEM))
                        .setTitle(event.getTitle())
                        .setContent(event.getContent())
                        .setBizType(event.getBizType())
                        .setBizId(event.getBizId())
                        .setJumpRoute(event.getJumpRoute())
                        .setReadFlag(0)
                        .setPushFlag(0)
                        .setDelFlag(0)
                        .setCreateBy(messageCreateBy(event.getMsgType()))
                        .setCreateTime(new Date()))
                .collect(Collectors.toList());
        try {
            this.saveBatch(messages);
        } catch (DuplicateKeyException e) {
            log.warn("[消息通知] batchSend 唯一键冲突跳过整批: size={}", messages.size());
            return;
        }
        // 按推送开关过滤接收人，再批量推送（同批 extras 一致，取首个事件组装）
        List<String> pushAliases = new ArrayList<>();
        for (AppMessageEntity message : messages) {
            if (shouldPush(message.getUserId(), message.getMsgType())) {
                pushAliases.add(message.getUserId());
            }
        }
        if (pushAliases.isEmpty()) {
            return;
        }
        AppMessageEvent template = toSave.get(0);
        Map<String, JPushResult> results = jPushService.pushAliasBatch(pushAliases,
                StrUtil.blankToDefault(template.getContent(), template.getTitle()), null, buildExtras(template));
        // 展开批次结果到 alias，逐条回写推送结果
        Map<String, JPushResult> byAlias = new HashMap<>();
        results.forEach((aliasList, result) -> {
            for (String alias : aliasList.split(",")) {
                byAlias.put(alias, result);
            }
        });
        for (AppMessageEntity message : messages) {
            JPushResult result = byAlias.get(message.getUserId());
            if (result != null) {
                updatePushResult(message.getId(), result);
            }
        }
    }

    @Override
    public IPage<AppMessageEntity> queryMessageList(String userId, String msgType, Integer pageNo, Integer pageSize) {
        int current = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int size = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, MAX_PAGE_SIZE);
        LambdaQueryWrapper<AppMessageEntity> wrapper = new LambdaQueryWrapper<AppMessageEntity>()
                .eq(AppMessageEntity::getUserId, userId)
                .eq(AppMessageEntity::getDelFlag, 0)
                .orderByDesc(AppMessageEntity::getCreateTime);
        if (StrUtil.isNotBlank(msgType)) {
            wrapper.eq(AppMessageEntity::getMsgType, msgType);
        }
        return this.page(new Page<>(current, size), wrapper);
    }

    @Override
    public Map<String, Long> unreadCount(String userId) {
        Map<String, Long> result = new HashMap<>(4);
        // 未知类型计入 total（保持角标准确）
        long total = 0;
        long gift = 0;
        long system = 0;
        List<Map<String, Object>> rows = this.listMaps(new QueryWrapper<AppMessageEntity>()
                .select("msg_type", "count(*) as cnt")
                .eq("user_id", userId)
                .eq("read_flag", 0)
                .eq("del_flag", 0)
                .groupBy("msg_type"));
        for (Map<String, Object> row : rows) {
            long cnt = row.get("cnt") == null ? 0 : Long.parseLong(String.valueOf(row.get("cnt")));
            total += cnt;
            if (MessageConstants.MSG_TYPE_GIFT.equals(String.valueOf(row.get("msg_type")))) {
                gift = cnt;
            } else if (MessageConstants.MSG_TYPE_SYSTEM.equals(String.valueOf(row.get("msg_type")))) {
                system = cnt;
            }
        }
        result.put("total", total);
        result.put("gift", gift);
        result.put("system", system);
        return result;
    }

    @Override
    public boolean read(String userId, String messageId) {
        Date now = new Date();
        LambdaUpdateWrapper<AppMessageEntity> wrapper = new LambdaUpdateWrapper<AppMessageEntity>()
                .eq(AppMessageEntity::getUserId, userId)
                .eq(AppMessageEntity::getReadFlag, 0)
                .set(AppMessageEntity::getReadFlag, 1)
                .set(AppMessageEntity::getReadTime, now);
        if (StrUtil.isNotBlank(messageId)) {
            // 单条：按 id + 归属校验
            wrapper.eq(AppMessageEntity::getId, messageId);
        }
        return this.update(wrapper);
    }

    @Override
    public boolean delete(String userId, String messageId) {
        if (StrUtil.isBlank(messageId)) {
            return false;
        }
        // 逻辑删除（按 id + 归属校验）
        return this.update(new LambdaUpdateWrapper<AppMessageEntity>()
                .eq(AppMessageEntity::getId, messageId)
                .eq(AppMessageEntity::getUserId, userId)
                .eq(AppMessageEntity::getDelFlag, 0)
                .set(AppMessageEntity::getDelFlag, 1));
    }

    @Override
    public int cleanExpiredMessages() {
        Date deadline = DateUtil.offsetDay(new Date(), -MessageConstants.RETAIN_DAYS);
        return this.baseMapper.delete(new LambdaQueryWrapper<AppMessageEntity>()
                .lt(AppMessageEntity::getCreateTime, deadline));
    }

    /** 幂等校验：biz_type + biz_id + user_id 已存在 */
    private boolean existsBizEvent(AppMessageEvent event) {
        if (StrUtil.isBlank(event.getBizType()) || StrUtil.isBlank(event.getBizId())) {
            return false;
        }
        return this.count(new LambdaQueryWrapper<AppMessageEntity>()
                .eq(AppMessageEntity::getBizType, event.getBizType())
                .eq(AppMessageEntity::getBizId, event.getBizId())
                .eq(AppMessageEntity::getUserId, event.getUserId())) > 0;
    }

    /** 推送开关判断：tbl_user_config 总开关 + 分类开关，未设置默认开启 */
    private boolean shouldPush(String userId, String msgType) {
        UserConfig config = userConfigService.queryConfigByUserId(userId);
        Integer pushEnabled = config == null || config.getPushEnabled() == null ? 1 : config.getPushEnabled();
        if (pushEnabled == 0) {
            return false;
        }
        Integer category;
        if (MessageConstants.MSG_TYPE_GIFT.equals(msgType)) {
            category = config == null || config.getPushGiftEnabled() == null ? 1 : config.getPushGiftEnabled();
        } else if (MessageConstants.MSG_TYPE_SYSTEM.equals(msgType)) {
            category = config == null || config.getPushSystemEnabled() == null ? 1 : config.getPushSystemEnabled();
        } else {
            category = 1;
        }
        return Objects.equals(category, 1);
    }

    /** extras 协议见方案 3.8 */
    private Map<String, String> buildExtras(AppMessageEvent event) {
        Map<String, String> extras = new HashMap<>(4);
        extras.put("msgType", StrUtil.blankToDefault(event.getMsgType(), MessageConstants.MSG_TYPE_SYSTEM));
        extras.put("bizType", StrUtil.nullToEmpty(event.getBizType()));
        extras.put("bizId", StrUtil.nullToEmpty(event.getBizId()));
        extras.put("jumpRoute", StrUtil.nullToEmpty(event.getJumpRoute()));
        return extras;
    }

    private void updatePushResult(String messageId, JPushResult result) {
        this.update(new LambdaUpdateWrapper<AppMessageEntity>()
                .eq(AppMessageEntity::getId, messageId)
                .set(AppMessageEntity::getPushFlag, result.isSuccess() ? 1 : 0)
                .set(AppMessageEntity::getPushStatus, result.isSuccess()
                        ? result.getMsgId() : StrUtil.sub(result.getMessage(), 0, 60)));
    }

    private String messageCreateBy(String msgType) {
        return StrUtil.blankToDefault(msgType, MessageConstants.MSG_TYPE_SYSTEM);
    }
}
