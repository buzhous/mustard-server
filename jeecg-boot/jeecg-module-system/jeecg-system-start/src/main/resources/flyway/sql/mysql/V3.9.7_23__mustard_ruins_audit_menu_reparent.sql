-- =====================================================================
-- V3.9.7_23 人工审核菜单归属调整
--   调整：人工审核菜单(id=1910000000000000011)由「殷墟管理」同级改为其子菜单
--   前置：V3.9.7_22 已执行
--   说明：按钮权限(审核通过/拒绝，id=...12/13)仍挂人工审核菜单下，无需调整
-- =====================================================================

UPDATE sys_permission
SET parent_id = (SELECT pid FROM (SELECT id AS pid FROM sys_permission WHERE name = '殷墟管理' AND del_flag = 0 LIMIT 1) t),
    menu_type = 1,
    sort_no = 1,
    update_time = NOW()
WHERE id = '1910000000000000011'
  AND EXISTS (SELECT 1 FROM (SELECT id FROM sys_permission WHERE name = '殷墟管理' AND del_flag = 0 LIMIT 1) t2);

-- 验证：人工审核应为殷墟管理子菜单，按钮挂其下
-- SELECT id, parent_id, name, url, menu_type, sort_no FROM sys_permission
--  WHERE id = '1910000000000000011' OR parent_id = '1910000000000000011'
--    OR id IN (SELECT id FROM (SELECT id FROM sys_permission WHERE name = '殷墟管理' AND del_flag = 0 LIMIT 1) t);
