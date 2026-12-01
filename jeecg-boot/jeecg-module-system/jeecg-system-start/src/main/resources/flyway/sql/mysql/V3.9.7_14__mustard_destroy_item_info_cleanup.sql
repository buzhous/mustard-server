-- 删除物品档案清理：sync 墓碑（status=3）对应的 tbl_item_info 行一并出库
-- 背景：destroyItemCompletely 原先只置 sync 墓碑（多端广播）不删 info 档案行，
--       导致云端物品档案残留——后台/资产视角"物品没删掉"、fields 快照（含敏感字段）残留
-- 恢复安全性：回收站数据独立存 tbl_item_recycle 不依赖 info；恢复后由 save 链路重建 info
-- 幂等：重复执行删除 0 行
DELETE FROM `tbl_item_info`
WHERE `id` IN (SELECT `item_id` FROM `tbl_item_sync` WHERE `status` = 3);
