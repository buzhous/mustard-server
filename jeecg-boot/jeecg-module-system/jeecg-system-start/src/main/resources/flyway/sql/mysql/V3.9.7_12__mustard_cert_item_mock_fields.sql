-- 证件票据 mock 物品字段快照校正（v2.5）
-- 背景：机动车行驶证 / 房屋租赁合同 两条 mock 数据为旧主题配置时代的物品快照
-- （含 购入时间5 / 数量7 / 等级4 / 属性组11，缺 证件号21 / 有效期范围22 / 标签组10 / 定位18），
-- 导致详情展示与证件票据新添加表单（9 字段口径）不一致
-- 处理：按证件票据新配置重写两条 mock 物品的 fields 快照
-- （保留 图标1/名称2/类别3/描述8/图片12，补充 标签组10/定位18/证件号21/有效期范围22，
--   移除 等级4/购入时间5/数量7/属性组11；sort 对齐证件票据主题配置）
-- 说明：仅按 name 精确匹配这两条 mock 物品，不影响真实用户数据；
--       新添加的证件物品走新表单，快照天然一致，无需处理
-- 幂等：UPDATE 为绝对值覆盖，重复执行结果一致
UPDATE `tbl_item_info`
SET `fields` = '[{"element":1,"name":"图标","sort":1,"isShow":1,"sensitivity":"public","content":{"value":"https://msdoss.buzhous.com/app/item_mock/mock_item_p1.jpg"}},{"element":2,"name":"名称","sort":2,"isShow":1,"sensitivity":"public","content":{"value":"机动车行驶证"}},{"element":3,"name":"类别","sort":3,"isShow":1,"sensitivity":"public","content":{"name":"证件票据","id":"2125379493790019585"}},{"element":10,"name":"标签组","sort":5,"isShow":1,"sensitivity":"public","content":{"value":[]}},{"element":18,"name":"定位","sort":9,"isShow":1,"sensitivity":"public","content":{"enabled":false}},{"element":21,"name":"证件号","sort":11,"isShow":1,"sensitivity":"private","content":{"value":"京AD10240"}},{"element":22,"name":"有效期范围","sort":12,"isShow":1,"sensitivity":"private","content":{"value":"2024-10-26 ~ 2026-10-26"}},{"element":8,"name":"描述","sort":15,"isShow":1,"sensitivity":"public","content":{"value":"家庭车辆行驶证原件，随车证件收纳"}},{"element":12,"name":"图片","sort":17,"isShow":1,"sensitivity":"public","content":{"value":["https://msdoss.buzhous.com/app/item_mock/mock_item_p1.jpg"]}}]'
WHERE `name` = '机动车行驶证';

UPDATE `tbl_item_info`
SET `fields` = '[{"element":1,"name":"图标","sort":1,"isShow":1,"sensitivity":"public","content":{"value":"https://msdoss.buzhous.com/app/item_mock/mock_item_p2.jpg"}},{"element":2,"name":"名称","sort":2,"isShow":1,"sensitivity":"public","content":{"value":"房屋租赁合同"}},{"element":3,"name":"类别","sort":3,"isShow":1,"sensitivity":"public","content":{"name":"证件票据","id":"2125379493790019585"}},{"element":10,"name":"标签组","sort":5,"isShow":1,"sensitivity":"public","content":{"value":[]}},{"element":18,"name":"定位","sort":9,"isShow":1,"sensitivity":"public","content":{"enabled":false}},{"element":21,"name":"证件号","sort":11,"isShow":1,"sensitivity":"private","content":{"value":"HT-2025-0901"}},{"element":22,"name":"有效期范围","sort":12,"isShow":1,"sensitivity":"private","content":{"value":"2025-09-01 ~ 2026-09-01"}},{"element":8,"name":"描述","sort":15,"isShow":1,"sensitivity":"public","content":{"value":"2025-2026 年度房屋租赁合同纸质文件，档案袋存放"}},{"element":12,"name":"图片","sort":17,"isShow":1,"sensitivity":"public","content":{"value":["https://msdoss.buzhous.com/app/item_mock/mock_item_p2.jpg"]}}]'
WHERE `name` = '房屋租赁合同';
