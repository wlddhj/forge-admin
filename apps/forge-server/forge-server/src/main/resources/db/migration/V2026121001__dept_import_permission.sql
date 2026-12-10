-- 为已有安装添加部门导入按钮权限，可重复执行。
-- 在目标业务库执行，无需传入参数。会修改 sys_menu、sys_role_menu、sys_tenant_package_menu。
INSERT INTO `sys_menu`
    (`menu_name`, `parent_id`, `route_path`, `component_path`, `redirect_path`, `icon`,
     `sort_order`, `menu_type`, `permission`, `status`, `visible`, `is_external`, `is_cached`)
SELECT '部门导入', parent.`id`, '', '', NULL, '', 5, 2, 'system:dept:import', 1, 1, 0, 0
FROM `sys_menu` parent
WHERE parent.`permission` = 'system:dept:list'
  AND parent.`menu_type` = 1
  AND parent.`deleted` = 0
  AND NOT EXISTS (
      SELECT 1 FROM `sys_menu`
      WHERE `permission` = 'system:dept:import' AND `deleted` = 0
  )
ORDER BY parent.`id`
LIMIT 1;

-- 平台和租户管理员默认授权。其他角色可由管理员在角色管理中单独配置。
INSERT IGNORE INTO `sys_role_menu` (`role_id`, `menu_id`)
SELECT role.`id`, button.`id`
FROM `sys_role` role
CROSS JOIN `sys_menu` button
WHERE role.`role_code` IN ('SUPER_ADMIN', 'TENANT_ADMIN')
  AND role.`deleted` = 0
  AND button.`permission` = 'system:dept:import'
  AND button.`deleted` = 0;

-- 默认套餐开通部门导入，其余套餐通过租户套餐配置开通。
INSERT IGNORE INTO `sys_tenant_package_menu` (`tenant_package_id`, `menu_id`)
SELECT package.`id`, button.`id`
FROM `sys_tenant_package` package
CROSS JOIN `sys_menu` button
WHERE package.`code` = 'default'
  AND package.`deleted` = 0
  AND button.`permission` = 'system:dept:import'
  AND button.`deleted` = 0;
