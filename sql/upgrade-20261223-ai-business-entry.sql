-- 业务 AI 入口升级。无需参数，先选择目标库，仅补充 sys_config 缺失的内置键。
-- 包含逻辑删除在内的任何同键记录均保留，重复执行不会覆盖管理员的关闭选择。
INSERT INTO sys_config
    (config_name, config_key, config_value, config_type, config_group, is_system, status, remark, deleted)
SELECT '业务 AI 入口', 'ai.business.entry.enabled', 'true', 'boolean', 'ai', 1, 1,
       '请在 AI 管理的模型配置页维护，影响全部租户', 0
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'ai.business.entry.enabled');

-- 返回异常记录时请先人工检查该参数，应用保持关闭，脚本不会恢复或修复既有数据。
SELECT id, config_key, status, deleted
FROM sys_config
WHERE config_key = 'ai.business.entry.enabled'
  AND (BINARY config_key <> BINARY 'ai.business.entry.enabled'
       OR COALESCE(deleted, 1) <> 0 OR COALESCE(is_system, 0) <> 1 OR COALESCE(status, 0) <> 1
       OR BINARY COALESCE(config_value, '') NOT IN ('true', 'false'));
