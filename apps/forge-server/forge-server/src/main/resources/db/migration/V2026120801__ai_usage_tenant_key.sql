-- 用途：按租户去重 AI 日用量，隔离不同租户共享的系统用户 ID。
-- 参数：在目标数据库执行。前置条件：ai_api_usage 已存在且含 tenant_id。
-- 影响：替换用量唯一键，保留已有记录。历史已合并的计数无法由本表拆回。
ALTER TABLE `ai_api_usage`
  DROP INDEX `uk_user_model_date`,
  ADD UNIQUE KEY `uk_tenant_user_model_date` (`tenant_id`, `user_id`, `model_id`, `usage_date`);
