-- =============================================================
-- S0 用户配置统一：giftReceiveEnabled 由 tbl_user 迁移至 tbl_user_config
-- 配套文档：docs/app-message-notification/消息通知功能方案.md（3.3）、消息通知任务清单.md（S0/S1）
-- 数据库：MySQL 5.7（ALTER 不支持 IF NOT EXISTS，重复执行会报 Duplicate column，属正常现象）
-- 执行方式：手动执行，请按 1 → 2 → 3 顺序执行，第 4 步用于验证
-- =============================================================

-- 1. tbl_user_config 新增接收赠送开关字段
ALTER TABLE `tbl_user_config`
    ADD COLUMN `gift_receive_enabled` int(1) NULL DEFAULT 1 COMMENT '是否允许接收赠送：0关闭 1开启（原 tbl_user.gift_receive_enabled 迁移）';

-- 2. 存量回填：已有配置行的用户，从 tbl_user 取原值（空值默认 1 开启）
UPDATE `tbl_user_config` uc
JOIN `tbl_user` u ON uc.user_id = u.id
SET uc.gift_receive_enabled = COALESCE(u.gift_receive_enabled, 1)
WHERE uc.gift_receive_enabled IS NULL;

-- 3. 无配置行的用户补建配置行
--    注意：id 为 bigint 雪花主键，不能用 UUID 字符串；此处生成 18 位纯数字（时间戳12+行号4+随机2），
--    理论上与 ASSIGN_ID 雪花（19 位、含年份高位）不冲突；同一批次 ≤9999 行内唯一
SET @row = 0;
INSERT INTO `tbl_user_config` (`id`, `user_id`, `gift_receive_enabled`, `create_time`, `update_time`)
SELECT
    CONCAT(DATE_FORMAT(NOW(), '%y%m%d%H%i%s'), LPAD((@row := @row + 1), 4, '0'), FLOOR(RAND() * 100)),
    u.id,
    COALESCE(u.gift_receive_enabled, 1),
    NOW(),
    NOW()
FROM `tbl_user` u
WHERE NOT EXISTS (SELECT 1 FROM `tbl_user_config` uc WHERE uc.user_id = u.id);

-- 4. 迁移验证（可选执行）：期望返回 0 行（即两表口径一致、无缺行）
SELECT u.id, u.gift_receive_enabled AS old_flag, uc.gift_receive_enabled AS new_flag
FROM `tbl_user` u
LEFT JOIN `tbl_user_config` uc ON uc.user_id = u.id
WHERE uc.id IS NULL
   OR (u.gift_receive_enabled IS NOT NULL AND uc.gift_receive_enabled <> u.gift_receive_enabled);

-- 说明：tbl_user.gift_receive_enabled 字段废弃但暂不删除（保留观察期），确认稳定后可手动执行：
-- ALTER TABLE `tbl_user` DROP COLUMN `gift_receive_enabled`;
