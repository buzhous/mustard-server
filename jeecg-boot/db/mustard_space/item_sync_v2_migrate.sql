-- ----------------------------
-- 物品同步 v2 存量初始化：tbl_item_sync → tbl_item_state（规格 M1 迁移）
-- 前置：先执行 item_sync_v2.sql 建表
-- 幂等：可重复执行（INSERT IGNORE 按主键去重，不覆盖已有行）
-- 不修改 tbl_item_sync（v1 混跑期继续使用）
--
-- 映射规则（v1 列语义：tbl_item_sync.status 为物品生命周期，3=已删除/销毁（doDestroy 统一标记）；
--            tbl_item_recycle.status=0 表示仍在回收站；sync_status 是上传 ack，与生命周期无关）：
--   骨架行（fields 为空，v1 makeSyncId 预建的未完成行）→ 跳过
--   status=3（已删除/销毁）且回收站仍有在站行 → status=1 回收站墓碑
--   status=3 且无在站回收站行（彻底删除/殷墟丢弃）→ status=2 销毁终态
--   其余（NORMAL 存活）                     → status=0
--   version_p=迁移时刻毫秒、version_l=0、version_d='server'
-- ----------------------------

INSERT IGNORE INTO `tbl_item_state`
  (`item_id`, `uid`, `version_p`, `version_l`, `version_d`, `status`, `payload`, `update_time`)
SELECT
  s.`item_id`,
  s.`user_id`,
  ROUND(UNIX_TIMESTAMP(NOW(3)) * 1000),
  0,
  'server',
  CASE
    WHEN s.`status` = 3 THEN
      CASE WHEN EXISTS (
        -- tbl_item_recycle 为 utf8mb4_0900_ai_ci，与其余 general_ci 表混比会报
        -- Illegal mix of collations，比较处显式 COLLATE 对齐
        SELECT 1 FROM `tbl_item_recycle` r
        WHERE r.`item_id` = s.`item_id` COLLATE utf8mb4_general_ci
          AND r.`user_id` = s.`user_id` COLLATE utf8mb4_general_ci
          AND r.`status` = 0
      ) THEN 1 ELSE 2 END
    ELSE 0
  END,
  JSON_OBJECT(
    'itemId',      s.`item_id`,
    'localId',     s.`local_id`,
    'inventoryId', s.`inventory_id`,
    'categoryId',  s.`category_id`,
    'name',        s.`name`,
    'icon',        s.`icon`,
    'quantity',    s.`quantity`,
    'level',       s.`level`,
    'price',       s.`price`,
    'description', s.`description`,
    'sort',        s.`sort`,
    'fields',      s.`fields`,
    'extendData',  s.`extend_data`,
    'attributes',  s.`attributes`,
    'tags',        s.`tags`
  ),
  COALESCE(s.`update_time`, s.`create_time`, NOW())
FROM `tbl_item_sync` s
WHERE s.`item_id` IS NOT NULL AND s.`item_id` <> ''
  AND NOT (s.`fields` IS NULL OR s.`fields` = '');

-- 校验（人工核对）：迁移行数应等于 tbl_item_sync 非骨架行数
-- SELECT COUNT(*) FROM tbl_item_state;
-- SELECT COUNT(*) FROM tbl_item_sync WHERE item_id IS NOT NULL AND item_id <> '' AND fields IS NOT NULL AND fields <> '';
