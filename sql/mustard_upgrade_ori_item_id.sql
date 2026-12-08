-- ori_item_id 机制 已于 2026-12-08 当日评估后整体移除（用户决策）：
--   撤回合并简化为「赠出方原实例回归；原实例已丢弃/销毁 → 按新增处理（复制原档案新建）」，
--   不再按 ori_item_id 检索同源实例。本文件仅保留 tbl_item_gift_receive.item_id（同单多批合并定位）。
-- 已执行的回退（dev 库）：
--   ALTER TABLE tbl_item_sync DROP INDEX idx_user_ori, DROP COLUMN ori_item_id;
--   ALTER TABLE tbl_item_gift DROP COLUMN ori_item_id;
-- 保留（勿回退）：
ALTER TABLE tbl_item_gift_receive
    ADD COLUMN item_id VARCHAR(64) NOT NULL DEFAULT '' COMMENT '本批领取落入的接收方实例itemId' AFTER gift_id;
