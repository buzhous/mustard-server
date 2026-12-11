package org.jeecg.modules.app.message.bean;

import lombok.Data;

/**
 * JPush 推送调用结果
 */
@Data
public class JPushResult {

    /** 是否成功（HTTP 200 且返回 msg_id） */
    private boolean success;

    /** 成功时的极光 msg_id */
    private String msgId;

    /** 失败原因（异常信息 / 极光 error.message） */
    private String message;

    public static JPushResult ok(String msgId) {
        JPushResult result = new JPushResult();
        result.setSuccess(true);
        result.setMsgId(msgId);
        return result;
    }

    public static JPushResult fail(String message) {
        JPushResult result = new JPushResult();
        result.setSuccess(false);
        result.setMessage(message);
        return result;
    }
}
