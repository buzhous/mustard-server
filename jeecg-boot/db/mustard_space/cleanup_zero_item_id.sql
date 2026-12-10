-- ----------------------------
-- 存量数据清理：全零 item_id 占位行（手动执行；可重复执行，幂等）
--
-- 背景：部分 v1 存量物品的 item_id 为 32 位全零占位「000...0」，同步 v2
--       状态表/操作日志中残留该类行。App 端已按无效 ID 处理：
--       扫码不定位、物品码不生成；服务端 SyncOpApplier 拒绝全零 itemId 的
--       op（reason=invalid-item-id，防 put 复活脏行）。
--
-- 配套：App 本地库 v12 迁移会将全零 remote_id 置回 ''，对应物品下次
--       编辑/上传时以新雪花 itemId 重新入库，无需在库内补号。
--
-- 执行顺序：先跑第 1 段核对查询确认分布，再执行第 2 段清理；服务端
--       SyncOpApplier 守卫与本脚本先后顺序均可（双向拦截）。
-- ----------------------------

-- ========== 1. 核对（只读）：全零 item_id 分布 ==========
SELECT 'tbl_item_state' AS tbl, COUNT(*) AS cnt FROM tbl_item_state
 WHERE TRIM(BOTH '0' FROM item_id) = '';
SELECT 'tbl_item_op' AS tbl, COUNT(*) AS cnt FROM tbl_item_op
 WHERE TRIM(BOTH '0' FROM item_id) = '';
-- v1 表分布（确认 v1 是否仍有在途依赖后再决定第 3 段是否执行）
SELECT 'tbl_item_sync' AS tbl, COUNT(*) AS cnt FROM tbl_item_sync
 WHERE item_id IS NOT NULL AND item_id <> '' AND TRIM(BOTH '0' FROM item_id) = '';

-- ========== 2. v2 清理（必选） ==========
-- 2.1 先清操作日志：全零 item_id 的 op 无审计价值，避免状态行删除后残留悬挂日志
DELETE FROM tbl_item_op WHERE TRIM(BOTH '0' FROM item_id) = '';
-- 2.2 再清状态表：全零行删除（App 已清空对应本地 remote_id，物品下次编辑/上传以新 itemId 重建）
DELETE FROM tbl_item_state WHERE TRIM(BOTH '0' FROM item_id) = '';

-- ========== 3. v1 清理（可选：v1 混跑期结束、确认无在途 v1 同步后执行） ==========
-- 警告：tbl_item_info / tbl_user_item_inventory / tbl_item_recycle 之间存在业务关联，
-- 且相关 DDL 不在本仓库内，执行前请先在测试环境演练并核对全零行的影响范围。
-- DELETE FROM tbl_item_sync WHERE item_id IS NOT NULL AND item_id <> ''
--   AND TRIM(BOTH '0' FROM item_id) = '';
