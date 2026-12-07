-- =============================================================
-- 赠送接收新玩法（v1.3）：用户级「允许接收赠送」开关
-- 任务编号：T1（dev-tasks.md）
-- 执行方式：手动执行（用户偏好，不走 flyway）
-- 幂等说明：仅首次执行；重复执行会报 Duplicate column，忽略即可
-- =============================================================

ALTER TABLE `tbl_user`
    ADD COLUMN `gift_receive_enabled` tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否允许接收赠送：1-允许，0-关闭' AFTER `intro`;

-- 关联新玩法状态枚举（仅代码层扩展，无 DDL）：
-- tbl_item_gift.status 新增取值：5-待确认(PENDING_CONFIRM)、6-已拒绝(REJECTED)
-- DIRECT 定向赠送有效期由创建时写入（+72h），无表结构变更
