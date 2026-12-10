-- 在目标业务库执行，无需参数。为 sys_dept 增加负责人账号列及索引，回填可精确匹配的历史负责人。
SET @dept_leader_column_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_dept' AND COLUMN_NAME = 'leader_user_id'),
    'SELECT 1',
    'ALTER TABLE `sys_dept` ADD COLUMN `leader_user_id` bigint DEFAULT NULL COMMENT ''负责人账号ID(sys_user.id)'' AFTER `leader`'
);
PREPARE dept_leader_stmt FROM @dept_leader_column_ddl;
EXECUTE dept_leader_stmt;
DEALLOCATE PREPARE dept_leader_stmt;

SET @dept_leader_index_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.STATISTICS
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_dept' AND INDEX_NAME = 'idx_leader_user_id'),
    'SELECT 1',
    'ALTER TABLE `sys_dept` ADD INDEX `idx_leader_user_id` (`leader_user_id`)'
);
PREPARE dept_leader_stmt FROM @dept_leader_index_ddl;
EXECUTE dept_leader_stmt;
DEALLOCATE PREPARE dept_leader_stmt;

-- 仅回填当前租户未删除、已启用的登录账号，保留其他历史姓名及已有绑定。
UPDATE `sys_dept` d
JOIN `sys_user` u
  ON u.`tenant_id` = d.`tenant_id`
 AND u.`username` = TRIM(d.`leader`)
 AND CAST(u.`username` AS BINARY) = CAST(TRIM(d.`leader`) AS BINARY)
 AND u.`deleted` = 0 AND u.`status` = 1
SET d.`leader_user_id` = u.`id`
WHERE d.`deleted` = 0 AND d.`leader_user_id` IS NULL
  AND d.`leader` IS NOT NULL AND TRIM(d.`leader`) <> '';
