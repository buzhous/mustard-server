package org.jeecg.modules.app.message.service.impl;

import cn.hutool.core.codec.Base64;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.app.message.bean.JPushResult;
import org.jeecg.modules.app.message.config.JPushConfig;
import org.jeecg.modules.app.message.constant.MessageConstants;
import org.jeecg.modules.app.message.service.IJPushService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.util.Collections.singletonList;

/**
 * 极光推送实现：REST POST /v3/push（Basic 鉴权），alias=芥子用户ID，
 * 超时 5s、失败重试 1 次；批量按 1000 alias/批分批。
 * 推送失败只返回结果由调用方记录 push_status，不抛异常
 */
@Slf4j
@Service
public class JPushServiceImpl implements IJPushService {

    private static final String PUSH_URL = "https://api.jpush.cn/v3/push";

    private static final int TIMEOUT_MS = 5000;

    @Autowired
    private JPushConfig jPushConfig;

    @Override
    public JPushResult pushAlias(String alias, String alert, String title, Map<String, String> extras) {
        if (StrUtil.isBlank(alias)) {
            return JPushResult.fail("alias为空");
        }
        return pushWithRetry(singletonList(alias), alert, title, extras);
    }

    @Override
    public Map<String, JPushResult> pushAliasBatch(List<String> aliases, String alert, String title,
                                                   Map<String, String> extras) {
        Map<String, JPushResult> results = new HashMap<>();
        if (aliases == null || aliases.isEmpty()) {
            return results;
        }
        for (int start = 0; start < aliases.size(); start += MessageConstants.JPUSH_ALIAS_BATCH_SIZE) {
            List<String> batch = new ArrayList<>(
                    aliases.subList(start, Math.min(start + MessageConstants.JPUSH_ALIAS_BATCH_SIZE, aliases.size())));
            results.put(String.join(",", batch), pushWithRetry(batch, alert, title, extras));
        }
        return results;
    }

    /** 单批推送，失败重试 1 次 */
    private JPushResult pushWithRetry(List<String> aliases, String alert, String title, Map<String, String> extras) {
        JPushResult result = doPushOnce(aliases, alert, title, extras);
        if (!result.isSuccess()) {
            log.warn("[JPush] 推送失败将重试: aliases={} reason={}", aliases, result.getMessage());
            result = doPushOnce(aliases, alert, title, extras);
        }
        return result;
    }

    private JPushResult doPushOnce(List<String> aliases, String alert, String title, Map<String, String> extras) {
        try {
            String notifyTitle = StrUtil.isNotBlank(title) ? title : jPushConfig.getDefaultTitle();
            // extras 协议见方案 3.8：msgType/bizType/bizId/jumpRoute
            JSONObject notification = new JSONObject()
                    .set("alert", alert)
                    .set("android", new JSONObject()
                            .set("alert", alert)
                            .set("title", notifyTitle)
                            .set("extras", extras))
                    .set("ios", new JSONObject()
                            .set("alert", alert)
                            .set("badge", "+1")
                            .set("sound", "default")
                            .set("extras", extras));
            JSONObject body = new JSONObject()
                    .set("platform", "all")
                    .set("audience", new JSONObject().set("alias", aliases))
                    .set("notification", notification);
            String auth = Base64.encode(jPushConfig.getAppKey() + ":" + jPushConfig.getMasterSecret());
            try (HttpResponse response = HttpRequest.post(PUSH_URL)
                    .header("Authorization", "Basic " + auth)
                    .header("Content-Type", "application/json;charset=UTF-8")
                    .body(body.toString())
                    .timeout(TIMEOUT_MS)
                    .execute()) {
                String respBody = response.body();
                if (!response.isOk()) {
                    return JPushResult.fail("HTTP " + response.getStatus() + " " + StrUtil.sub(respBody, 0, 120));
                }
                String msgId = JSONUtil.parseObj(respBody).getStr("msg_id");
                if (StrUtil.isEmpty(msgId)) {
                    return JPushResult.fail("响应缺少msg_id: " + StrUtil.sub(respBody, 0, 120));
                }
                return JPushResult.ok(msgId);
            }
        } catch (Exception e) {
            log.error("[JPush] 推送异常: aliases={}", aliases, e);
            return JPushResult.fail(e.getMessage());
        }
    }
}
