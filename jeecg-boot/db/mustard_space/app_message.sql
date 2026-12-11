-- ----------------------------
-- App 消息通知：消息表建表 + 用户配置表推送开关字段
-- 配套方案：docs/app-message-notification/消息通知功能方案.md（3.3 数据模型）
-- 幂等性：新表 IF NOT EXISTS；加列含存在性说明（重复执行如报 Duplicate column 可忽略该条）
-- 注意：gift_receive_enabled 已由 user_config_migrate.sql（S0）先行添加，本脚本不重复添加
-- ----------------------------

-- ----------------------------
-- 1. App 消息中心表（App 内消息中心数据源；推送状态仅记录结果，推送失败不影响消息展示）
-- 幂等键：biz_type + biz_id + user_id 唯一（同一业务事件对同一用户只产生一条消息）
-- ----------------------------
CREATE TABLE IF NOT EXISTS `tbl_app_message` (
  `id`          bigint       NOT NULL COMMENT '主键(雪花)',
  `user_id`     varchar(32)  NOT NULL COMMENT '接收人用户Id(tbl_user.id)',
  `msg_type`    varchar(16)  NOT NULL COMMENT '消息类型:system系统,gift赠送(可扩展)',
  `title`       varchar(64)  NOT NULL COMMENT '消息标题',
  `content`     varchar(255) DEFAULT NULL COMMENT '消息摘要内容',
  `biz_type`    varchar(32)  NOT NULL COMMENT '业务事件:gift_create/gift_respond/gift_receive/gift_cancel/gift_claim_return/system_notice',
  `biz_id`      varchar(64)  DEFAULT NULL COMMENT '业务主键(giftId/系统消息发送批次号),幂等键:biz_type+biz_id+user_id',
  `jump_route`  varchar(128) DEFAULT NULL COMMENT '点击跳转路由(如giftDetail:xxx;空-进消息中心)',
  `read_flag`   tinyint      DEFAULT 0 COMMENT '已读状态:0未读,1已读',
  `read_time`   datetime     DEFAULT NULL COMMENT '已读时间',
  `push_flag`   tinyint      DEFAULT 0 COMMENT '是否推送:0否(未推送/开关关闭),1是',
  `push_status` varchar(64)  DEFAULT NULL COMMENT '推送结果:JPush msg_id / 失败原因',
  `del_flag`    tinyint      DEFAULT 0 COMMENT '删除标记:0正常,1已删(逻辑删除)',
  `create_by`   varchar(50)  DEFAULT NULL COMMENT '创建来源(gift/system)',
  `create_time` datetime     DEFAULT NULL COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_biz_event` (`biz_type`, `biz_id`, `user_id`),
  KEY `idx_msg_user_read` (`user_id`, `read_flag`),
  KEY `idx_msg_user_type_time` (`user_id`, `msg_type`, `create_time`),
  KEY `idx_msg_create_time` (`create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'App消息中心';

-- ----------------------------
-- 2. tbl_user_config 新增推送开关（未设置默认开启；独立列便于查询统计，不塞 configs JSON）
--    push_enabled        推送总开关：关闭后不收系统通知栏推送，消息中心仍正常接收
--    push_gift_enabled   赠送推送开关
--    push_system_enabled 系统推送开关
-- 重复执行如报 Duplicate column 可忽略
-- ----------------------------
ALTER TABLE `tbl_user_config`
  ADD COLUMN `push_enabled`        int DEFAULT 1 COMMENT '推送总开关:1开启,0关闭(未设置默认开启)',
  ADD COLUMN `push_gift_enabled`   int DEFAULT 1 COMMENT '赠送推送开关:1开启,0关闭',
  ADD COLUMN `push_system_enabled` int DEFAULT 1 COMMENT '系统推送开关:1开启,0关闭';
