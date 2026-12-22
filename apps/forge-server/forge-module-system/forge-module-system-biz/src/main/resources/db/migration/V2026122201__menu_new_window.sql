-- 为站内菜单增加新窗口开关。无参数，选定业务库后执行，只修改 sys_menu 表结构。
-- 存量菜单默认在当前窗口打开，HTTP(S) 外链仍始终新开。重复执行保留已配置的开关。
SET @menu_window_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_menu' AND COLUMN_NAME = 'is_new_window'),
    'SELECT 1',
    'ALTER TABLE sys_menu ADD COLUMN is_new_window TINYINT NOT NULL DEFAULT 0 COMMENT ''站内菜单是否新窗口打开(0:否 1:是)'' AFTER is_external'
);
PREPARE menu_window_stmt FROM @menu_window_ddl;
EXECUTE menu_window_stmt;
DEALLOCATE PREPARE menu_window_stmt;
