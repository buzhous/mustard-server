-- ----------------------------
-- 物品同步 v2：Op-Log + 整物品 HLC-LWW（规格见 specs/item-sync-v2-spec.md 2.5 节）
-- 手动执行一次即可，可重复执行（CREATE TABLE IF NOT EXISTS）
-- ----------------------------

-- 当前状态表（同步权威）
CREATE TABLE IF NOT EXISTS `tbl_item_state` (
  `item_id`    varchar(64)  NOT NULL COMMENT '物品全局主键（客户端 ULID 或 v1 迁移 itemId）',
  `uid`        varchar(64)  NOT NULL COMMENT '归属用户',
  `version_p`  bigint       NOT NULL DEFAULT 0 COMMENT 'HLC 物理分量（毫秒）',
  `version_l`  int          NOT NULL DEFAULT 0 COMMENT 'HLC 逻辑分量',
  `version_d`  varchar(64)  NOT NULL DEFAULT '' COMMENT 'HLC 设备分量（固定值 server 表示服务端直写）',
  `status`     tinyint      NOT NULL DEFAULT 0 COMMENT '0 存活 / 1 回收站墓碑 / 2 销毁终态（殷墟，不可复活）',
  `payload`    text         DEFAULT NULL COMMENT '整物品状态 JSON（put 快照，对协议层不透明）',
  `update_time` datetime(3) DEFAULT NULL COMMENT '更新时间（毫秒精度：双游标 (update_time,item_id) 翻页依赖）',
  PRIMARY KEY (`item_id`),
  KEY `idx_uid_time` (`uid`, `update_time`),
  KEY `idx_uid_status` (`uid`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='物品同步v2-当前状态表';

-- 操作日志（append-only，审计与幂等）
CREATE TABLE IF NOT EXISTS `tbl_item_op` (
  `op_id`     varchar(64)  NOT NULL COMMENT 'opId（ULID，上传幂等键）',
  `item_id`   varchar(64)  NOT NULL COMMENT '物品全局主键',
  `uid`       varchar(64)  NOT NULL COMMENT '归属用户',
  `hlc_p`     bigint       NOT NULL COMMENT 'HLC 物理分量',
  `hlc_l`     int          NOT NULL COMMENT 'HLC 逻辑分量',
  `device_id` varchar(64)  NOT NULL COMMENT '操作来源设备',
  `op_type`   varchar(8)   NOT NULL COMMENT 'put / delete / destroy',
  `quantity`  int          DEFAULT NULL COMMENT 'destroy 部分数量',
  `result`    varchar(16)  NOT NULL COMMENT 'applied / stale / locked / rejected / error',
  `create_time` datetime(3) NOT NULL COMMENT '到达时间',
  PRIMARY KEY (`op_id`),
  KEY `idx_item` (`item_id`, `create_time`),
  KEY `idx_uid_time` (`uid`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='物品同步v2-操作日志';
