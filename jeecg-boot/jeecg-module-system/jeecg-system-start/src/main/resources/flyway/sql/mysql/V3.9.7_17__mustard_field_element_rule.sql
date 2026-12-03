-- 字段规则入表（组件规则统一维护分发）
-- 1) tbl_field_element 新增 sensitivity / visible / content_rule / attributes 四列，移除 input_type（引用清查：App 渲染走专属卡片、服务端纯透传，无真实消费方）
-- 2) 组件定稿 27 条（1~22、27、29、30、32、33）：移除 23 发行方/平台、24 权益有效期、25 账号标识、26 兑换码、28 云端存放位置、31 成色评级、34 维护记录
-- 3) content_rule = slots 结构（键 = content 顶层槽位名，值 = 类型 + 约束），词表由服务端 SlotKeys/SlotType/SlotItemType 枚举校验（fail-fast，无端内置兜底）
-- 4) value_type 决议移除（内容契约由 slots 承担）；改名：29 品牌型号→品牌信息、30 序列号SN→序列号
-- 5) 幂等：ALTER 需 MySQL 8（DROP COLUMN INSTANT）；UPDATE 按 element 精确覆盖

ALTER TABLE `tbl_field_element`
    ADD COLUMN `sensitivity`  varchar(16) NOT NULL DEFAULT 'private' COMMENT '敏感级：public 可公开 / private 私有 / restricted 受限（AI 展示白名单口径）' AFTER `field_key`,
    ADD COLUMN `visible`      tinyint      NOT NULL DEFAULT 1 COMMENT '是否可见：1 显示 0 隐藏（全端不渲染、AI 不产出，存量数据保留）' AFTER `is_required`,
    ADD COLUMN `content_rule` json         NULL COMMENT '内容规则（slots：槽位名=content顶层键，槽位=类型+约束；NULL=未配置合法）' AFTER `visible`,
    ADD COLUMN `attributes`   json         NULL COMMENT '组件自身扩展属性（键值对，按约定消费，仅校验为 JSON object）' AFTER `content_rule`,
    DROP COLUMN `input_type`;

-- ----------------------------
-- 27 条规则回填（sensitivity / visible / content_rule；可见性全部 1）
-- ----------------------------
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"url": {"type": "url", "maxLength": 500}}}' WHERE `element` = 1;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 25, "placeholder": "物品名称"}}}' WHERE `element` = 2;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"id": {"type": "string"}, "name": {"type": "string", "maxLength": 15}}}' WHERE `element` = 3;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"value": {"type": "int", "min": 1, "max": 5}}}' WHERE `element` = 4;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"date": {"type": "date", "pastYears": 70, "futureYears": 1}}}' WHERE `element` = 5;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"price": {"type": "number", "min": 0, "max": 999999999, "decimalScale": 2}}}' WHERE `element` = 6;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"value": {"type": "int", "min": 1, "max": 999999}}}' WHERE `element` = 7;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 500, "placeholder": "输入描述"}}}' WHERE `element` = 8;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 128, "placeholder": "输入特殊描述"}}}' WHERE `element` = 9;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"tags": {"type": "array", "item": "string", "maxCount": 5}}}' WHERE `element` = 10;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"attributes": {"type": "array", "item": "attribute", "maxCount": 10}}}' WHERE `element` = 11;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"medias": {"type": "array", "item": "media", "maxCount": 9, "mediaTypes": ["image"]}}}' WHERE `element` = 12;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"medias": {"type": "array", "item": "media", "maxCount": 1, "mediaTypes": ["video"]}}}' WHERE `element` = 13;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 500, "minLines": 5, "placeholder": "输入内容"}, "medias": {"type": "array", "item": "media", "maxCount": 3, "mediaTypes": ["image", "video"]}}}' WHERE `element` = 14;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"attachments": {"type": "array", "item": "media", "maxCount": 9}}}' WHERE `element` = 15;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"url": {"type": "url", "maxLength": 255}, "name": {"type": "string", "maxLength": 255}, "type": {"type": "string"}}}' WHERE `element` = 16;
UPDATE `tbl_field_element` SET `sensitivity` = 'restricted', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 32, "placeholder": "输入密码"}}}' WHERE `element` = 17;
UPDATE `tbl_field_element` SET `sensitivity` = 'restricted', `visible` = 1, `content_rule` = '{"slots": {"latitude": {"type": "string"}, "longitude": {"type": "string"}, "address": {"type": "string"}}}' WHERE `element` = 18;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 20000, "minLines": 5, "placeholder": "输入正文"}}}' WHERE `element` = 19;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"url": {"type": "url", "maxLength": 255}, "name": {"type": "string", "maxLength": 255}, "type": {"type": "string"}}}' WHERE `element` = 20;
UPDATE `tbl_field_element` SET `sensitivity` = 'restricted', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 24, "placeholder": "输入证件号"}}}' WHERE `element` = 21;
UPDATE `tbl_field_element` SET `sensitivity` = 'restricted', `visible` = 1, `content_rule` = '{"slots": {"daterange": {"type": "daterange", "pastYears": 70, "futureYears": 30}}}' WHERE `element` = 22;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 128, "placeholder": "输入链上凭证"}}}' WHERE `element` = 27;
UPDATE `tbl_field_element` SET `sensitivity` = 'public', `visible` = 1, `content_rule` = '{"slots": {"brand": {"type": "string", "maxLength": 25}, "model": {"type": "string", "maxLength": 25}}}', `name` = '品牌信息' WHERE `element` = 29;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"text": {"type": "string", "maxLength": 64, "placeholder": "输入序列号"}}}', `name` = '序列号' WHERE `element` = 30;
UPDATE `tbl_field_element` SET `sensitivity` = 'private', `visible` = 1, `content_rule` = '{"slots": {"value": {"type": "object"}}}' WHERE `element` = 32;
UPDATE `tbl_field_element` SET `sensitivity` = 'restricted', `visible` = 1, `content_rule` = '{"slots": {"medias": {"type": "array", "item": "media", "maxCount": 9}}}' WHERE `element` = 33;

-- ----------------------------
-- 移除 7 个收敛组件（23/24/25/26/28/31/34；产品未上线，直接删行，扩展位自 23 起重新可用）
-- ----------------------------
DELETE FROM `tbl_field_element` WHERE `element` IN (23, 24, 25, 26, 28, 31, 34);
