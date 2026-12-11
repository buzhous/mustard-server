package org.jeecg.modules.app.message.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import org.jeecg.modules.app.message.entity.AppMessageEntity;
import org.jeecg.modules.app.message.event.AppMessageEvent;

import java.util.List;
import java.util.Map;

/**
 * App 消息中心服务：落库 + 推送 + 消息管理
 */
public interface IAppMessageService extends IService<AppMessageEntity> {

    /**
     * 发送单条消息：幂等校验（biz_type+biz_id+user_id）→ 落库 → 推送开关判断 → JPush 推送 → 回写推送结果
     * 全程异常安全（调用方多为事件监听器），推送失败不影响消息展示
     */
    void send(AppMessageEvent event);

    /**
     * 批量发送（后台系统消息用）：幂等过滤 → 分批落库 → 按推送开关过滤后 JPush 批量推送 → 回写推送结果
     */
    void batchSend(List<AppMessageEvent> events);

    /**
     * 消息列表：del_flag=0，create_time 倒序，msg_type 可选筛选
     */
    IPage<AppMessageEntity> queryMessageList(String userId, String msgType, Integer pageNo, Integer pageSize);

    /**
     * 未读数：返回 total / gift / system（供角标与分类未读）
     */
    Map<String, Long> unreadCount(String userId);

    /**
     * 标记已读：messageId 为空时全部已读；单条按 id 校验归属
     */
    boolean read(String userId, String messageId);

    /**
     * 删除消息（逻辑删除 del_flag=1），校验消息归属当前用户
     */
    boolean delete(String userId, String messageId);

    /**
     * 清理超过保留期（90 天）的消息（物理删除，含 del_flag=1 残留），MessageCleanJob 调用
     */
    int cleanExpiredMessages();
}
