package org.jeecg.modules.app.message.constant;

/**
 * 消息中心常量：消息类型 / 业务事件类型 / 消息保留期
 * 消息模板与产生点见《消息通知功能方案》3.4
 */
public final class MessageConstants {

    private MessageConstants() {
    }

    /** 消息类型：赠送 */
    public static final String MSG_TYPE_GIFT = "gift";

    /** 消息类型：系统 */
    public static final String MSG_TYPE_SYSTEM = "system";

    /** 业务事件：发起赠送（通知接收人） */
    public static final String BIZ_TYPE_GIFT_CREATE = "gift_create";

    /** 业务事件：赠送被响应（拒绝，通知赠送人；免确认制下无接受节点） */
    public static final String BIZ_TYPE_GIFT_RESPOND = "gift_respond";

    /** 业务事件：赠送领取成功（通知赠送人） */
    public static final String BIZ_TYPE_GIFT_RECEIVE = "gift_receive";

    /** 业务事件：赠送取消（通知接收人） */
    public static final String BIZ_TYPE_GIFT_CANCEL = "gift_cancel";

    /** 业务事件：托管物收回（通知赠送人本人） */
    public static final String BIZ_TYPE_GIFT_CLAIM_RETURN = "gift_claim_return";

    /** 业务事件：后台系统消息 */
    public static final String BIZ_TYPE_SYSTEM_NOTICE = "system_notice";

    /** 消息保留天数（到期由 MessageCleanJob 物理清理） */
    public static final int RETAIN_DAYS = 90;

    /** JPush 单次 API alias 上限，批量超出分批 */
    public static final int JPUSH_ALIAS_BATCH_SIZE = 1000;
}
