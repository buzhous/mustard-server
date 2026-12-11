package org.jeecg.modules.app.message.event;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * App 消息事件载体：业务侧（赠送节点/后台发送）只发布本事件，
 * 文案在发布方组装为最终内容，监听器不回查业务表
 */
@Data
@Accessors(chain = true)
public class AppMessageEvent {

    /** 接收人用户ID（JPush alias） */
    private String userId;

    /** 消息类型：gift / system */
    private String msgType;

    /** 消息标题 */
    private String title;

    /** 消息摘要内容（最终文案） */
    private String content;

    /** 业务事件类型（MessageConstants.BIZ_TYPE_*） */
    private String bizType;

    /** 业务主键（giftId/批次号），幂等键 biz_type+biz_id+user_id */
    private String bizId;

    /** 点击跳转路由（如 giftDetail:xxx；空-进消息中心） */
    private String jumpRoute;
}
