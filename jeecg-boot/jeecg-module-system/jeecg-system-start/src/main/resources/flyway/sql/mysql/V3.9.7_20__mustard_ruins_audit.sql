-- =====================================================================
-- V3.9.7_20 殷墟丢弃审核 + 敏感词过滤
--   1. 新增敏感词表 tbl_sensitive_word + 种子词（后台可增删改/启停）
--   2. tbl_item_ruins 新增审核字段 audit_status / audit_hit_words / audit_time
--   3. 存量殷墟记录全量置为自动过审（audit_status=1，避免历史物品消失）
--   4. sys_permission 新增"敏感词管理"菜单及按钮权限
-- 说明：
--   审核状态：0待审核 1自动过审 2待人工审核 3人工过审 4审核拒绝
--   放行条件 audit_status IN (1,3)，独立于原 status 生命周期
-- =====================================================================

-- 1. 敏感词表
CREATE TABLE IF NOT EXISTS `tbl_sensitive_word` (
  `id`          varchar(36)  NOT NULL COMMENT '主键',
  `word`        varchar(64)  NOT NULL COMMENT '敏感词',
  `category`    varchar(32)  DEFAULT NULL COMMENT '类别：赌博/色情/诈骗/广告/暴恐/违禁品/其他',
  `status`      tinyint      NOT NULL DEFAULT 1 COMMENT '状态：1启用 0停用',
  `remark`      varchar(500) DEFAULT NULL COMMENT '备注',
  `create_time` datetime     DEFAULT NULL COMMENT '创建时间',
  `update_time` datetime     DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sensitive_word_word` (`word`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='敏感词库（殷墟审核用）';

-- 2. 种子敏感词（常见违禁类别示例，管理员可在后台维护）
INSERT IGNORE INTO `tbl_sensitive_word` (`id`, `word`, `category`, `status`, `remark`, `create_time`, `update_time`) VALUES
-- 赌博类
('sw_seed_0001', '赌场',     '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0002', '博彩',     '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0003', '六合彩',   '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0004', '外围下注', '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0005', '诈金花',   '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0006', '百家乐',   '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0007', '棋牌代理', '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0008', '上分下分', '赌博', 1, '种子词', NOW(), NOW()),
-- 色情类
('sw_seed_0009', '裸聊',     '色情', 1, '种子词', NOW(), NOW()),
('sw_seed_0010', '援交',     '色情', 1, '种子词', NOW(), NOW()),
('sw_seed_0011', '约炮',     '色情', 1, '种子词', NOW(), NOW()),
('sw_seed_0012', '卖片',     '色情', 1, '种子词', NOW(), NOW()),
('sw_seed_0013', '特殊服务', '色情', 1, '种子词', NOW(), NOW()),
-- 诈骗/导流类
('sw_seed_0014', '刷单',         '诈骗', 1, '种子词', NOW(), NOW()),
('sw_seed_0015', '兼职日结',     '诈骗', 1, '种子词', NOW(), NOW()),
('sw_seed_0016', '高额返利',     '诈骗', 1, '种子词', NOW(), NOW()),
('sw_seed_0017', '转账到安全账户', '诈骗', 1, '种子词', NOW(), NOW()),
('sw_seed_0018', '解冻费',       '诈骗', 1, '种子词', NOW(), NOW()),
('sw_seed_0019', '保证金退还',   '诈骗', 1, '种子词', NOW(), NOW()),
('sw_seed_0020', '中奖缴税',     '诈骗', 1, '种子词', NOW(), NOW()),
-- 广告/违禁导流类
('sw_seed_0021', '加微信',   '广告', 1, '种子词', NOW(), NOW()),
('sw_seed_0022', '加V',      '广告', 1, '种子词', NOW(), NOW()),
('sw_seed_0023', '加QQ',     '广告', 1, '种子词', NOW(), NOW()),
('sw_seed_0024', '私聊购买', '广告', 1, '种子词', NOW(), NOW()),
('sw_seed_0025', '代充',     '广告', 1, '种子词', NOW(), NOW()),
('sw_seed_0026', '出售账号', '广告', 1, '种子词', NOW(), NOW()),
('sw_seed_0027', '回收金币', '广告', 1, '种子词', NOW(), NOW()),
('sw_seed_0028', '免费领取', '广告', 1, '种子词', NOW(), NOW()),
-- 暴恐/违禁品类
('sw_seed_0029', '炸弹',       '暴恐', 1, '种子词', NOW(), NOW()),
('sw_seed_0030', '爆炸装置',   '暴恐', 1, '种子词', NOW(), NOW()),
('sw_seed_0031', '枪支买卖',   '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0032', '弹药出售',   '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0033', '管制刀具',   '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0034', '毒品',       '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0035', '冰毒',       '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0036', '迷药',       '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0037', '假币',       '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0038', '假发票',     '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0039', '代办证件',   '违禁品', 1, '种子词', NOW(), NOW()),
('sw_seed_0040', '身份证套用', '违禁品', 1, '种子词', NOW(), NOW()),
-- 其他常见违禁
('sw_seed_0041', '外挂',     '其他', 1, '种子词', NOW(), NOW()),
('sw_seed_0042', '开挂代打', '其他', 1, '种子词', NOW(), NOW()),
('sw_seed_0043', '洗钱',     '其他', 1, '种子词', NOW(), NOW()),
('sw_seed_0044', '套现',     '其他', 1, '种子词', NOW(), NOW()),
('sw_seed_0045', '赌博网站', '赌博', 1, '种子词', NOW(), NOW()),
('sw_seed_0046', '色情网站', '色情', 1, '种子词', NOW(), NOW()),
('sw_seed_0047', '钓鱼链接', '诈骗', 1, '种子词', NOW(), NOW()),
('sw_seed_0048', '病毒木马', '其他', 1, '种子词', NOW(), NOW());

-- 3. 殷墟表新增审核字段
ALTER TABLE `tbl_item_ruins`
  ADD COLUMN `audit_status`   tinyint      NOT NULL DEFAULT 0 COMMENT '审核状态: 0待审核 1自动过审 2待人工审核 3人工过审 4审核拒绝' AFTER `status`,
  ADD COLUMN `audit_hit_words` varchar(500) DEFAULT NULL COMMENT '命中的敏感词（逗号分隔，截断500）' AFTER `audit_status`,
  ADD COLUMN `audit_time`     datetime     DEFAULT NULL COMMENT '审核时间' AFTER `audit_hit_words`;

-- 4. 存量刷数：未过审的全量置为自动过审（历史物品照常展示）
UPDATE `tbl_item_ruins`
SET `audit_status` = 1, `audit_time` = NOW()
WHERE `audit_status` IS NULL OR `audit_status` = 0;

-- 5. 菜单：敏感词管理（一级页面菜单 + 按钮权限）
INSERT INTO sys_permission
  (id, parent_id, name, url, component, is_route, component_name, redirect,
   menu_type, perms, perms_type, sort_no, always_show, icon, is_leaf, keep_alive,
   hidden, hide_tab, description, create_by, create_time, update_by, update_time,
   del_flag, rule_flag, status, internal_or_external)
  VALUES
  ('1910000000000000001', '0', '敏感词管理', '/sensitive/word', 'sensitive/word/index',
   1, 'sensitive-word', NULL,
   0, NULL, '0', 99, 0, 'ant-design:stop-outlined', 1, 0,
   0, 0, '殷墟丢弃审核敏感词库维护', 'admin', NOW(), NULL, NULL,
   0, 0, '1', 0);

INSERT INTO sys_permission
  (id, parent_id, name, url, component, is_route, component_name, redirect,
   menu_type, perms, perms_type, sort_no, always_show, icon, is_leaf, keep_alive,
   hidden, hide_tab, description, create_by, create_time, update_by, update_time,
   del_flag, rule_flag, status, internal_or_external)
  VALUES
  ('1910000000000000002', '1910000000000000001', '新增敏感词', NULL, NULL,
   0, NULL, NULL, 2, 'sensitive/word:add', '1', 1, 0, NULL, 1, 0,
   0, 0, NULL, 'admin', NOW(), NULL, NULL, 0, 0, '1', 0),
  ('1910000000000000003', '1910000000000000001', '编辑敏感词', NULL, NULL,
   0, NULL, NULL, 2, 'sensitive/word:edit', '1', 2, 0, NULL, 1, 0,
   0, 0, NULL, 'admin', NOW(), NULL, NULL, 0, 0, '1', 0),
  ('1910000000000000004', '1910000000000000001', '删除敏感词', NULL, NULL,
   0, NULL, NULL, 2, 'sensitive/word:delete', '1', 3, 0, NULL, 1, 0,
   0, 0, NULL, 'admin', NOW(), NULL, NULL, 0, 0, '1', 0),
  ('1910000000000000005', '1910000000000000001', '刷新词库缓存', NULL, NULL,
   0, NULL, NULL, 2, 'sensitive/word:refresh', '1', 4, 0, NULL, 1, 0,
   0, 0, NULL, 'admin', NOW(), NULL, NULL, 0, 0, '1', 0);
