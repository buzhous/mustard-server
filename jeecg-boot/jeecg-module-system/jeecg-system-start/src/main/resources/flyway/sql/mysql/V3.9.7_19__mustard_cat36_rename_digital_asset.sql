-- 全局系统分类更名（V13）：sys_cat_36「虚拟资产」→「数字资产」
-- 范围：系统分类 + 对应主题（主题名 = 分类名）+ 由该系统分类实例化且仍为默认名的用户分类
-- 幂等：全部按旧名条件更新，重复执行结果一致；
--       不修改已应用的历史种子（V3.9.7_1/_6 保持原文），由本迁移统一纠偏，
--       全新库按种子插入旧名后同样会被本迁移更名，终态一致

-- 1. 系统分类（名称唯一键 uk_system_category_name，库内无「数字资产」重名项）
UPDATE `tbl_system_category`
SET `name`       = '数字资产',
    `remark`     = '各类平台账号、会员、网盘空间、数字权益、点卡、充值卡、数字证书、非游戏类数字资产；游戏内道具归入游戏道具',
    `update_time` = NOW()
WHERE `id` = 'sys_cat_36'
  AND `name` = '虚拟资产';

-- 2. 分类主题（item_cate 关联 sys_cat_36，主题名跟随分类名）
UPDATE `tbl_topic`
SET `topic_name` = '数字资产'
WHERE `item_cate` = 'sys_cat_36'
  AND `topic_name` = '虚拟资产';

-- 3. 用户分类实例化记录：仅同步仍保持默认名的记录，用户已自定义名称不覆盖
UPDATE `tbl_user_category`
SET `name` = '数字资产'
WHERE `system_id` = 'sys_cat_36'
  AND `name` = '虚拟资产';
