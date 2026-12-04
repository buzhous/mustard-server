-- =====================================================================
-- V3.9.7_22 殷墟人工审核菜单
--   后台新增「人工审核」菜单：人工审核池（未审核0 + 命中敏感词待人工审核2）
--   挂载：与「殷墟管理」菜单同级（取其 parent_id），无殷墟管理菜单则挂根目录
--   幂等：WHERE NOT EXISTS，按固定 id 判断
-- =====================================================================

-- 1. 人工审核菜单（页面）
INSERT INTO sys_permission
  (id, parent_id, name, url, component, is_route, component_name, redirect,
   menu_type, perms, perms_type, sort_no, always_show, icon, is_leaf, keep_alive,
   hidden, hide_tab, description, create_by, create_time, update_by, update_time,
   del_flag, rule_flag, status, internal_or_external)
SELECT
  '1910000000000000011',
  IFNULL((SELECT parent_id FROM sys_permission WHERE name = '殷墟管理' AND del_flag = 0 LIMIT 1), '0'),
  '人工审核', '/ruins/auditPool', 'ruins/auditPool/index',
  1, 'ruins-auditPool', NULL,
  0, NULL, '0', 90, 0, 'ant-design:audit-outlined', 1, 0,
  0, 0, '殷墟人工审核池（未审核/命中敏感词待人工审核）', 'admin', NOW(), NULL, NULL,
  0, 0, '1', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_permission WHERE id = '1910000000000000011');

-- 2. 按钮权限：通过 / 拒绝
INSERT INTO sys_permission
  (id, parent_id, name, url, component, is_route, component_name, redirect,
   menu_type, perms, perms_type, sort_no, always_show, icon, is_leaf, keep_alive,
   hidden, hide_tab, description, create_by, create_time, update_by, update_time,
   del_flag, rule_flag, status, internal_or_external)
SELECT
  '1910000000000000012', '1910000000000000011', '审核通过', NULL, NULL,
  0, NULL, NULL, 2, 'ruins/auditPool:pass', '1', 1, 0, NULL, 1, 0,
  0, 0, NULL, 'admin', NOW(), NULL, NULL, 0, 0, '1', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_permission WHERE id = '1910000000000000012');

INSERT INTO sys_permission
  (id, parent_id, name, url, component, is_route, component_name, redirect,
   menu_type, perms, perms_type, sort_no, always_show, icon, is_leaf, keep_alive,
   hidden, hide_tab, description, create_by, create_time, update_by, update_time,
   del_flag, rule_flag, status, internal_or_external)
SELECT
  '1910000000000000013', '1910000000000000011', '审核拒绝', NULL, NULL,
  0, NULL, NULL, 2, 'ruins/auditPool:reject', '1', 2, 0, NULL, 1, 0,
  0, 0, NULL, 'admin', NOW(), NULL, NULL, 0, 0, '1', 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_permission WHERE id = '1910000000000000013');
