-- 证件票据主题字段裁剪（v2.5）：证件类物品无购入时间/价格/数量语义
-- 移除 element 5 购入时间 / 6 价格 / 7 数量，保留其余 9 字段
-- （图标1 / 名称2 / 类别3 / 标签组10 / 定位18 / 证件号21 / 有效期范围22 / 描述8 / 图片12）
-- 数量口径：主题未提供数量输入时，App 端保存默认 1 且不渲染输入行、详情不展示数量行
-- 幂等：UPDATE 为绝对值覆盖，重复执行结果一致
UPDATE `tbl_topic`
SET `fields` = '[{"element":1,"name":"图标","sort":1,"isShow":1},{"element":2,"name":"名称","sort":2,"isShow":1},{"element":3,"name":"类别","sort":3,"isShow":1},{"element":10,"name":"标签组","sort":5,"isShow":1},{"element":18,"name":"定位","sort":9,"isShow":1},{"element":21,"name":"证件号","sort":11,"isShow":1},{"element":22,"name":"有效期范围","sort":12,"isShow":1},{"element":8,"name":"描述","sort":15,"isShow":1},{"element":12,"name":"图片","sort":17,"isShow":1}]'
WHERE `topic_code` = 'cat_29';
