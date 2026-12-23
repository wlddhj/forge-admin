-- 为项目立项增加立项日期、开标时间和参标单位数。无参数，在已安装示例插件的目标库执行。
-- 只补齐 demo_biz_project 缺少的列，原有记录保持空值。可重复执行。
SELECT CONCAT_WS(', ',
    IF(COUNT(CASE WHEN COLUMN_NAME = 'project_date' THEN 1 END) = 0,
       'ADD COLUMN `project_date` DATE DEFAULT NULL COMMENT ''立项日期'' AFTER `total_amount`', NULL),
    IF(COUNT(CASE WHEN COLUMN_NAME = 'bid_opening_time' THEN 1 END) = 0,
       'ADD COLUMN `bid_opening_time` DATETIME DEFAULT NULL COMMENT ''开标时间'' AFTER `project_date`', NULL),
    IF(COUNT(CASE WHEN COLUMN_NAME = 'bidder_count' THEN 1 END) = 0,
       'ADD COLUMN `bidder_count` INT DEFAULT NULL COMMENT ''参标单位数（非负整数）'' AFTER `bid_opening_time`', NULL)
) INTO @project_columns
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'demo_biz_project';

SET @project_ddl = IF(@project_columns = '', 'SELECT 1', CONCAT('ALTER TABLE `demo_biz_project` ', @project_columns));
PREPARE project_stmt FROM @project_ddl;
EXECUTE project_stmt;
DEALLOCATE PREPARE project_stmt;
