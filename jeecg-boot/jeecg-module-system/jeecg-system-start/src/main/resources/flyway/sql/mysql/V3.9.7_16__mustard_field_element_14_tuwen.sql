-- 字段字典 element 14 改名：文图视附件 → 图文，field_key 同步 attachments → imageText
-- 语义升级：图文 = 文本（content.value，≤500 字）+ 混合媒体（content.medias，图/视频合计 ≤3）
-- 媒体列表走契约内 content.medias（ElementContentVO.medias，服务端 typed 往返可保留；
-- 历史 content.images 为契约外键，经服务端写入链会被丢弃）
-- 幂等：仅命中改名前数据，重复执行无变化
-- 注：update_time ON UPDATE 自动刷新，字段字典版本号随之失效，App 端自动重拉字典
UPDATE `tbl_field_element`
SET `name` = '图文', `field_key` = 'imageText'
WHERE `element` = 14 AND `field_key` = 'attachments';

-- 主题字段配置（tbl_topic.fields）与 MIP profile（tbl_topic.mip_profile）冗余存有展示名，
-- App 表单/详情优先用字典名，但部分渲染直接取 field.name / profile name，需同步改名
-- 幂等：仅命中 '"name":"文图视附件"' 字面量，重复执行无变化；
-- 安全性：该串仅作为展示名值出现，content 用户数据不含
UPDATE `tbl_topic`
SET `fields` = REPLACE(`fields`, '"name":"文图视附件"', '"name":"图文"')
WHERE `fields` LIKE '%"name":"文图视附件"%';

UPDATE `tbl_topic`
SET `mip_profile` = REPLACE(`mip_profile`, '"name":"文图视附件"', '"name":"图文"')
WHERE `mip_profile` LIKE '%"name":"文图视附件"%';

-- 物品字段快照（tbl_item_info.fields）同样冗余展示名，同步改名
UPDATE `tbl_item_info`
SET `fields` = REPLACE(`fields`, '"name":"文图视附件"', '"name":"图文"')
WHERE `fields` LIKE '%"name":"文图视附件"%';

