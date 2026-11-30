-- fields 组件对象可见性字段改名：isShow → visible（值保持 1/0 不变）
-- 适用范围：tbl_topic.fields（主题字段配置）+ tbl_item_info.fields（物品字段快照）
-- 说明：产品未上线，无旧版兼容包袱，历史迁移文件（V3.9.7_6/11/12）不改——
--       全新环境先执行历史迁移再执行本迁移即可收敛到 visible
-- 幂等：REPLACE 仅命中 '"isShow":' 键模式，已改名的数据重复执行无变化
-- 安全性：isShow 仅作为 fields 对象键出现，content.value 用户数据不含该字符串
UPDATE `tbl_topic`
SET `fields` = REPLACE(`fields`, '"isShow":', '"visible":')
WHERE `fields` LIKE '%"isShow":%';

UPDATE `tbl_item_info`
SET `fields` = REPLACE(`fields`, '"isShow":', '"visible":')
WHERE `fields` LIKE '%"isShow":%';
