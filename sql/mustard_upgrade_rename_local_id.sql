-- =====================================================================
-- ori_id → local_id 全量列改名升级脚本（2026-12-08）
-- 适用库：MySQL 8.0+（RENAME COLUMN / RENAME INDEX 均为 8.0 语法）
--   MySQL 5.7 请将 `ALTER TABLE ... RENAME COLUMN ori_id TO local_id`
--   改写为 `ALTER TABLE ... CHANGE ori_id local_id <原列定义>`；
--   RENAME INDEX 为 5.7+ 语法，5.7 可用。
-- 前置：mustard_mip_upgrade_v1.sql 已执行（tbl_item_lineage 已建表）。
-- 幂等性：RENAME COLUMN 重复执行会报 1091（列不存在），按需跳过已升级库；
--   注释修正段带 information_schema 存在性判断，可重复执行。
-- =====================================================================
-- 语义口径（统一注释，务必与代码注释保持一致）：
--   localId = 物品初始Id：物品创建时生成，非唯一约束
--   （同 localId 可对应多个实例，副本/流转场景共享）；
--   全局唯一定位以服务端 itemId 为准。
--   原列注释『物品全局唯一标识』为误解口径，本脚本一并修正。
-- 兼容策略（改名后的读取兼容，均已在服务端代码实现）：
--   1) 服务端请求向 VO（ItemSyncReqVO/MakeSyncIdReqVO/TransferInReqVO/
--      ItemInfoCreateVO/ItemSyncDownloadReqVO）已加 @JsonAlias("oriId")，
--      兼容旧 App 队列存量 payload_json 中仍带的 'oriId' 键；
--   2) LineageService 读端兼容改名前账本哈希域（事件体键 ori_id/parent_ori），
--      verify 对存量行按旧键名重算哈希，新旧链均可校验；
--   3) App 端二维码物品码（mustard://item?localId/oriId）兼容解析已于 2026-12-08
--      随 localId 收敛口径移除，扫码不再按 localId/oriId 解析物品。
-- =====================================================================
-- 表清单来源：逐实体核对 @TableName + mapper 注解 SQL（RuinsOfficialMapper/
-- AilingItemAdminMapper/AilingLineageAdminMapper/ItemSyncMapper）中 ori_id 列引用：
--   tbl_item_info / tbl_item_sync / tbl_item_gift / tbl_item_recycle /
--   tbl_item_ruins（app ItemRuins 与 admin ItemRuinsAdmin 同表）/
--   tbl_item_storage_in / tbl_open_webhook_event / tbl_item_lineage
-- =====================================================================

-- ---------- 1. 八张业务表：ori_id → local_id ----------
ALTER TABLE `tbl_item_info`          RENAME COLUMN `ori_id` TO `local_id`;
ALTER TABLE `tbl_item_sync`          RENAME COLUMN `ori_id` TO `local_id`;
ALTER TABLE `tbl_item_gift`          RENAME COLUMN `ori_id` TO `local_id`;
ALTER TABLE `tbl_item_recycle`       RENAME COLUMN `ori_id` TO `local_id`;
ALTER TABLE `tbl_item_ruins`         RENAME COLUMN `ori_id` TO `local_id`;
ALTER TABLE `tbl_item_storage_in`    RENAME COLUMN `ori_id` TO `local_id`;
ALTER TABLE `tbl_open_webhook_event` RENAME COLUMN `ori_id` TO `local_id`;
ALTER TABLE `tbl_item_lineage`       RENAME COLUMN `ori_id` TO `local_id`;

-- ---------- 2. tbl_item_lineage 特殊处理 ----------
-- 2.1 父物品列改名（拆分派生 spawn 场景）
ALTER TABLE `tbl_item_lineage` RENAME COLUMN `parent_ori` TO `parent_local_id`;

-- 2.2 列注释修正：ori_id 误解口径（全局唯一标识）→ 物品初始Id；idempotency_key 拼写同步
ALTER TABLE `tbl_item_lineage`
    MODIFY COLUMN `local_id` VARCHAR(64) NOT NULL COMMENT '物品初始Id（localId，非唯一）';
ALTER TABLE `tbl_item_lineage`
    MODIFY COLUMN `parent_local_id` VARCHAR(64) DEFAULT NULL COMMENT '拆分派生时的父物品localId(spawn事件)';
ALTER TABLE `tbl_item_lineage`
    MODIFY COLUMN `idempotency_key` VARCHAR(128) DEFAULT NULL COMMENT '幂等键:local_id+event_type+业务单号';

-- 2.3 索引改名：idx_ori(ori_id,occurred_at) → idx_local(local_id,occurred_at)
--     列已随 RENAME COLUMN 自动带过去，仅改索引名
ALTER TABLE `tbl_item_lineage` RENAME INDEX `idx_ori` TO `idx_local`;

-- ---------- 3. 其余七张表：local_id 列注释统一修正 ----------
-- 说明：RENAME COLUMN 不改注释，历史注释多为『原始Id』等旧口径；
-- 通过 information_schema 取原列定义（类型/可空性）动态拼 MODIFY，
-- 不猜测类型，避免覆盖失真。前提假设：ori_id 列无特殊 DEFAULT
-- （业务赋值列；若个别表存在 DEFAULT，请按 SHOW CREATE TABLE 核对补齐）。
DROP PROCEDURE IF EXISTS rename_local_id_comments;
DELIMITER $$
CREATE PROCEDURE rename_local_id_comments()
BEGIN
    DECLARE v_table    VARCHAR(64);
    DECLARE v_col_type VARCHAR(256);
    DECLARE v_nullable VARCHAR(32);
    DECLARE v_ddl      TEXT;
    DECLARE done       INT DEFAULT 0;
    DECLARE cur CURSOR FOR
        SELECT TABLE_NAME
        FROM information_schema.TABLES
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME IN ('tbl_item_info', 'tbl_item_sync', 'tbl_item_gift',
                             'tbl_item_recycle', 'tbl_item_ruins',
                             'tbl_item_storage_in', 'tbl_open_webhook_event');
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;
    OPEN cur;
    read_loop: LOOP
        FETCH cur INTO v_table;
        IF done = 1 THEN
            LEAVE read_loop;
        END IF;
        IF EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = v_table
                     AND COLUMN_NAME = 'local_id') THEN
            SELECT COLUMN_TYPE,
                   IF(IS_NULLABLE = 'NO', ' NOT NULL', ' NULL DEFAULT NULL')
                     INTO v_col_type, v_nullable
            FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE()
              AND TABLE_NAME = v_table
              AND COLUMN_NAME = 'local_id';
            SET v_ddl = CONCAT('ALTER TABLE `', v_table,
                               '` MODIFY COLUMN `local_id` ', v_col_type, v_nullable,
                               ' COMMENT ''物品初始Id（localId，非唯一）''');
            SET @ddl_sql = v_ddl;
            PREPARE stmt FROM @ddl_sql;
            EXECUTE stmt;
            DEALLOCATE PREPARE stmt;
        END IF;
    END LOOP;
    CLOSE cur;
END$$
DELIMITER ;
CALL rename_local_id_comments();
DROP PROCEDURE IF EXISTS rename_local_id_comments;

-- ---------- 4. 执行结果自检 ----------
-- 4.1 全部 local_id / parent_local_id 列与注释
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND COLUMN_NAME IN ('local_id', 'parent_local_id')
ORDER BY TABLE_NAME, COLUMN_NAME;

-- 4.2 期望仅命中 idx_local（且不残留 idx_ori）
SHOW INDEX FROM `tbl_item_lineage` WHERE Key_name IN ('idx_local', 'idx_ori');
