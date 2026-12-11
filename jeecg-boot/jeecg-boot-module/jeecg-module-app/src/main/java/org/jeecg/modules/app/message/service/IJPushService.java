package org.jeecg.modules.app.message.service;

import org.jeecg.modules.app.message.bean.JPushResult;

import java.util.List;
import java.util.Map;

/**
 * 极光推送服务：alias（芥子用户ID）定向推送，REST POST /v3/push
 */
public interface IJPushService {

    /**
     * 按 alias 定向推送
     *
     * @param alias  用户ID
     * @param alert  通知内容（notification.alert = 消息 content）
     * @param title  通知标题（空取默认「芥子空间」）
     * @param extras 附加键值（msgType/bizType/bizId/jumpRoute，App 按协议路由）
     * @return 推送结果（成功带 msg_id，失败带原因）
     */
    JPushResult pushAlias(String alias, String alert, String title, Map<String, String> extras);

    /**
     * 按 alias 批量推送（单次 API 上限 1000，超出自动分批；逐批返回结果，key 为逗号拼接的 alias）
     */
    Map<String, JPushResult> pushAliasBatch(List<String> aliases, String alert, String title,
                                            Map<String, String> extras);
}
