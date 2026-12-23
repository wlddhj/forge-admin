-- 统一系统布尔配置的存储值。无参数，选定目标库后执行，可重复运行。
-- 只转换 sys_config 未删除的布尔记录，保留其他类型的数字和自定义备注。
-- 业务 AI 入口只接受严格的 true/false，异常记录由模型配置单独处理，避免误开启。
UPDATE sys_config
SET config_value = CASE TRIM(config_value) WHEN '1' THEN 'true' ELSE 'false' END
WHERE deleted = 0 AND config_type = 'boolean'
  AND config_key <> 'ai.business.entry.enabled'
  AND CAST(TRIM(config_value) AS BINARY) IN ('1', '0');

-- 只替换故障转移开关的旧版默认说明。
UPDATE sys_config
SET remark = '开启后，非流式调用主模型失败时会自动切换到同类型的备用模型'
WHERE deleted = 0 AND config_type = 'boolean'
  AND config_key = 'ai.model.fallback-enabled'
  AND remark = '非流式调用主模型失败时自动切换同类型备用模型（0=关闭）';
