-- ========================================
-- 岗位所属部门 —— sys_position 补 dept_id 列（老库兜底）与 idx_dept_id 索引
-- 存量库升级：幂等可重跑；全新库 init.sql 已含
-- ========================================

DELIMITER $$
DROP PROCEDURE IF EXISTS `upgrade_20261127_position_dept` $$
CREATE PROCEDURE `upgrade_20261127_position_dept`()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'sys_position'
                     AND COLUMN_NAME = 'dept_id') THEN
        ALTER TABLE `sys_position`
            ADD COLUMN `dept_id` BIGINT NULL COMMENT '部门ID' AFTER `position_code`;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE()
                     AND TABLE_NAME = 'sys_position'
                     AND INDEX_NAME = 'idx_dept_id') THEN
        ALTER TABLE `sys_position` ADD INDEX `idx_dept_id` (`dept_id`);
    END IF;
END $$
DELIMITER ;
CALL `upgrade_20261127_position_dept`();
DROP PROCEDURE IF EXISTS `upgrade_20261127_position_dept`;
