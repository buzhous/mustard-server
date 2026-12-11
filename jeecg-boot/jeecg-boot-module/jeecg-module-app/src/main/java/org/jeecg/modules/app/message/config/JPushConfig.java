package org.jeecg.modules.app.message.config;

import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * JPush 推送配置：凭据仅存服务端，禁止下发客户端
 * 优先级：环境变量 / 启动参数 / yml(jpush.*) > 代码默认值（生产 master-secret 建议走环境变量 JPUSH_MASTER_SECRET）
 */
@Data
@Component
public class JPushConfig {

    @Value("${jpush.app-key:${JPUSH_APP_KEY:eec5e736c8c2d176eaa3a024}}")
    private String appKey;

    @Value("${jpush.master-secret:${JPUSH_MASTER_SECRET:4851be98ac777cb2b4d1c87d}}")
    private String masterSecret;

    @Value("${jpush.default-title:${JPUSH_DEFAULT_TITLE:芥子空间}}")
    private String defaultTitle;
}
