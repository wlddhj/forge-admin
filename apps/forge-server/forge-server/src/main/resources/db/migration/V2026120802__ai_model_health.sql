-- 用途：区分模型人工启停和健康探测。参数：在目标数据库执行。
-- 影响：为 ai_model_config 增加 health_status。旧状态 2 表示上次探测异常，
-- 缺少历史启停信息，迁移时按停用保留，平台管理员可独立探测后重新启用。
ALTER TABLE `ai_model_config`
  ADD COLUMN `health_status` tinyint NOT NULL DEFAULT 0
  COMMENT '健康探测(0:未探测 1:正常 2:异常)' AFTER `status`;
UPDATE `ai_model_config` SET `health_status` = 2, `status` = 0 WHERE `status` = 2;
