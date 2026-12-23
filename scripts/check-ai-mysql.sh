#!/usr/bin/env bash
# 校验 AI 空库初始化、旧库升级、菜单分组、应用收藏、任务中心、评测中心及租户发布、成本账单与预算、事件和心跳、BOT 汇报授权与去重、长期记忆的回复来源、个人方法、经验贡献、个人助手、MCP 工具、在线服务超时、调用诊断和 Agent 调用的权限及数据保留。
# 同时校验 6D 工具审批策略列、首次审批索引、字典以及历史待办的兼容性，6D+ 公开仓库免审批资格和 6D++ 认证核验默认关闭且升级幂等。
# 7C-2 检查团队交接配置可空、存量默认关闭、重复升级保留分工规则。
# 核对模型启停和连接标签在新库、重复升级后的文字和颜色。
# 7B-2.1 检查自动化中心入口和类型字典。保留原菜单及套餐权限，重复升级不恢复已撤销的入口。
# 7B-2 检查岗位和尝试的可空身份快照、MCP 调用去重及升级兼容性。
# 7B-1 验证身份与调用预算的表、授权、历史数据及重复升级。
# 7A 核对向导来源字段可重复迁移，既有配置保持空值。
# 6F-3 检查旧运行兼容、原运行重试唯一性和重复升级。
# 6E 检查运行索引、旧审计空值兼容及重复升级保留追踪数据。
# 默认创建临时 MySQL 8.0 容器。传 --native 时使用本机 MySQL 独立临时目录和 Unix socket。
# 只写本次临时实例和目录，退出时清理。不会连接应用数据库，也不读取本机 MySQL 配置。
set -euo pipefail
cd "$(dirname "$0")/.."

scratch="$(mktemp -d /tmp/forge-ai-mysql.XXXXXX)"
container=''
server_pid=''
cleanup() {
    if [[ -n "$server_pid" ]]; then
        kill "$server_pid" 2>/dev/null || true
        wait "$server_pid" 2>/dev/null || true
    fi
    if [[ -n "$container" ]]; then
        docker rm -f "$container" >/dev/null 2>&1 || true
    fi
    rm -rf "$scratch"
}
trap cleanup EXIT

case "${1:-}" in
    --native)
        mysqld --no-defaults --initialize-insecure --datadir="$scratch/data" --log-error="$scratch/mysql.log"
        mysqld --no-defaults --skip-networking --datadir="$scratch/data" --socket="$scratch/db.sock" \
            --pid-file="$scratch/db.pid" --log-error="$scratch/mysql.log" &
        server_pid=$!
        mysql_client=(mysql --no-defaults --protocol=socket --socket="$scratch/db.sock")
        ;;
    '')
        container="$(docker run --detach --rm --env MYSQL_ALLOW_EMPTY_PASSWORD=yes mysql:8.0)"
        mysql_client=(docker exec -i "$container" mysql --no-defaults --protocol=tcp --host=127.0.0.1)
        ;;
    *)
        echo "用法: bash scripts/check-ai-mysql.sh [--native]" >&2
        exit 2
        ;;
esac
sql() { "${mysql_client[@]}" --user=root --default-character-set=utf8mb4 --batch --skip-column-names "$@"; }
for ((attempt=0; attempt<90; attempt++)); do
    if sql -e 'SELECT 1' >/dev/null 2>&1; then break; fi
    sleep 1
done
sql -e 'SELECT VERSION(); CREATE DATABASE agent_fresh; CREATE DATABASE agent_upgrade'

for database in agent_fresh agent_upgrade; do
    sql "$database" < sql/init.sql
    sql "$database" < sql/init-ai.sql
done

# 用旧字段、旧合同任务和卡在执行中的已批准待办构造升级入口。
sql agent_upgrade < sql/upgrade-20261209-contract-draft-task.sql
sql agent_upgrade <<'SQL'
DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission='ai:automation:query');
DELETE FROM sys_menu WHERE permission='ai:automation:query';
DELETE FROM sys_dict_data WHERE dict_type='ai_automation_kind';
DELETE FROM sys_dict_type WHERE dict_type='ai_automation_kind';
DELETE FROM sys_dict_data WHERE dict_type IN ('ai_model_status', 'ai_model_health_status');
DELETE FROM sys_dict_type WHERE dict_type IN ('ai_model_status', 'ai_model_health_status');
ALTER TABLE ai_agent_config DROP COLUMN creation_template;
ALTER TABLE ai_agent_team DROP COLUMN task_plan;
INSERT INTO ai_agent_team(team_code,team_name,supervisor_prompt,tenant_id) VALUES('legacy-team','原团队','原调度规则',7);
ALTER TABLE ai_agent_run DROP INDEX uk_retry_of_run_id, DROP COLUMN retry_of_run_id;
DROP TRIGGER IF EXISTS ai_task_event_task_insert;
DROP TRIGGER IF EXISTS ai_task_event_task_update;
DROP TRIGGER IF EXISTS ai_task_event_job_insert;
DROP TRIGGER IF EXISTS ai_task_event_job_update;
DROP TRIGGER IF EXISTS ai_task_event_bot_insert;
DROP TRIGGER IF EXISTS ai_task_event_bot_update;
DROP TRIGGER IF EXISTS ai_task_event_run_insert;
DROP TRIGGER IF EXISTS ai_task_event_run_update;
DROP TRIGGER IF EXISTS ai_task_event_step_insert;
DROP TRIGGER IF EXISTS ai_task_event_todo_insert;
DROP TRIGGER IF EXISTS ai_task_event_todo_update;
DROP TABLE ai_cost_call, ai_cost_period, ai_cost_budget;
ALTER TABLE ai_model_config DROP COLUMN price_time;
DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission LIKE 'ai:cost:%');
DELETE FROM sys_menu WHERE permission LIKE 'ai:cost:%';
DELETE FROM sys_dict_data WHERE dict_type LIKE 'ai_cost_%';
DELETE FROM sys_dict_type WHERE dict_type LIKE 'ai_cost_%';
ALTER TABLE ai_agent_run DROP INDEX idx_run_pilot, DROP COLUMN pilot_batch_id;
DROP TABLE ai_evaluation_item, ai_evaluation_batch, ai_evaluation_set;
DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission LIKE 'ai:evaluation:%');
DELETE FROM sys_menu WHERE permission LIKE 'ai:evaluation:%';
DELETE FROM sys_dict_data WHERE dict_type LIKE 'ai_evaluation_%';
DELETE FROM sys_dict_type WHERE dict_type LIKE 'ai_evaluation_%';
DROP TABLE ai_task_event;
ALTER TABLE ai_agent_run DROP COLUMN heartbeat_time, DROP COLUMN current_step;
DROP TABLE ai_agent_task, ai_agent_approval_resume, ai_agent_operation;
ALTER TABLE ai_agent_todo DROP COLUMN approver_ids, DROP INDEX idx_agent_approval_scope, DROP COLUMN approval_scope;
DELETE FROM sys_dict_data WHERE dict_type = 'ai_tool_approval';
DELETE FROM sys_dict_type WHERE dict_type = 'ai_tool_approval';
ALTER TABLE ai_agent_config DROP COLUMN skill_bindings;
DROP TABLE ai_skill_audit, ai_skill_version, ai_skill;
DROP TABLE ai_bot_identity;
-- 按权限清除自增编号的按钮，验证旧库能完全从增量脚本重建。
DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission='ai:bot:identity');
DELETE FROM sys_menu WHERE permission='ai:bot:identity';
DROP TABLE ai_mcp_service, ai_mcp_call, ai_mcp_setting;
DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission LIKE 'ai:mcp:%');
DELETE FROM sys_menu WHERE permission LIKE 'ai:mcp:%';
DELETE FROM sys_dict_data WHERE dict_type IN ('ai_mcp_result', 'ai_mcp_tool');
DELETE FROM sys_dict_type WHERE dict_type IN ('ai_mcp_result', 'ai_mcp_tool');
DROP TABLE ai_assistant_method_use, ai_assistant_setting;
DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission='ai:assistant:query');
DELETE FROM sys_menu WHERE permission='ai:assistant:query';
DROP TABLE ai_personal_method, ai_experience_contribution, ai_experience_copy;
DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission IN ('ai:experience:assist','ai:experience:contribute','ai:experience:authorize','ai:experience:platform'));
DELETE FROM sys_menu WHERE permission IN ('ai:experience:assist','ai:experience:contribute','ai:experience:authorize','ai:experience:platform');
DELETE FROM sys_dict_data WHERE dict_type='ai_contribution_state';
DELETE FROM sys_dict_type WHERE dict_type='ai_contribution_state';
DROP TABLE ai_experience, ai_application_preference;
DELETE FROM sys_dict_data WHERE dict_type='ai_application_category';
DELETE FROM sys_dict_type WHERE dict_type='ai_application_category';
DELETE FROM sys_dict_data WHERE dict_type IN ('ai_task_source','ai_task_state');
DELETE FROM sys_dict_type WHERE dict_type IN ('ai_task_source','ai_task_state');
ALTER TABLE ai_agent_run DROP INDEX idx_parent_task, DROP COLUMN parent_task_id;
DELETE FROM sys_role_menu WHERE menu_id IN (385,386);
DELETE FROM sys_menu WHERE id IN (385,386);
INSERT INTO sys_menu (id, menu_name, parent_id, route_path, menu_type, permission)
VALUES (385, '自定义菜单', 0, '/custom-app', 1, 'custom:app'), (386, '其他入口', 0, '/custom-center', 1, 'custom:center');
DROP TABLE ai_memory, ai_memory_audit, ai_memory_setting;
DROP TABLE ai_agent_access, ai_bot_report_rule, ai_bot_report, ai_bot_execution, ai_bot, ai_agent_job_execution;
DROP TABLE ai_tenant_skill_audit, ai_tenant_skill_version, ai_tenant_skill, ai_skill_grant, ai_tenant_skill_binding;
DELETE FROM sys_role_menu WHERE menu_id BETWEEN 350 AND 377;
DELETE FROM sys_menu WHERE id BETWEEN 350 AND 377;
-- 还原旧版平铺菜单，模拟预留编号冲突、局部授权和自定义页面名称。
UPDATE sys_menu SET parent_id = 300 WHERE parent_id BETWEEN 380 AND 383;
UPDATE sys_menu SET menu_name = CASE id WHEN 331 THEN 'Agent管理' WHEN 2551 THEN 'Agent团队'
    WHEN 346 THEN 'Agent任务' WHEN 340 THEN 'SQL白名单' END WHERE id IN (331,2551,346,340);
UPDATE sys_menu SET menu_name = '我的资料', visible = 0 WHERE id = 310;
DELETE FROM sys_role_menu WHERE menu_id BETWEEN 380 AND 384;
DELETE FROM sys_menu WHERE id BETWEEN 380 AND 384;
INSERT INTO sys_menu (id, menu_name, parent_id, route_path, menu_type, permission)
VALUES (380, '已有菜单', 0, '/custom', 1, 'custom:list');
INSERT INTO sys_role_menu (role_id, menu_id) VALUES (9901,331), (9902,336);
INSERT INTO sys_tenant_package_menu (tenant_package_id, menu_id) VALUES (9901,310), (9901,334);
DELETE FROM sys_dict_data WHERE dict_type IN ('ai_skill_state','ai_skill_action','ai_tool_risk','ai_bot_state','ai_bot_execution_state','ai_bot_trigger','ai_bot_budget_state','ai_bot_report_event','ai_bot_report_state','ai_job_trigger','ai_job_execution_state','ai_memory_scope','ai_memory_action','ai_experience_state','ai_experience_reason');
DELETE FROM sys_dict_type WHERE dict_type IN ('ai_skill_state','ai_skill_action','ai_tool_risk','ai_bot_state','ai_bot_execution_state','ai_bot_trigger','ai_bot_budget_state','ai_bot_report_event','ai_bot_report_state','ai_job_trigger','ai_job_execution_state','ai_memory_scope','ai_memory_action','ai_experience_state','ai_experience_reason');
ALTER TABLE ai_agent_run DROP COLUMN execution_profile, DROP COLUMN failure_code;
ALTER TABLE ai_agent_run_step RENAME COLUMN `error` TO error_msg;
INSERT INTO ai_agent_run(id,user_id,tenant_id) VALUES (101,71,7);
INSERT INTO ai_agent_run_step(run_id,seq,node_name,step_type,status,error_msg,tenant_id)
VALUES (101,1,'decision','LLM','FAILED','legacy-error',7);
INSERT INTO ai_agent_todo(id,run_id,title,status,tenant_id) VALUES (201,101,'legacy approval','APPROVED',7);
INSERT INTO ct_template_draft_task(id,tenant_id,user_id,category_id,category_name,requirements,chapter_count,
    completed_chapters,status,checkpoint_json)
VALUES (301,7,71,12,'采购','保留已完成章节',4,1,'RUNNING','{"chapters":["第 1 章"]}');
SQL

migrations=apps/forge-server/forge-server/src/main/resources/db/migration
ai_migrations=apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/resources/db/migration
sql agent_upgrade < sql/upgrade-20261025-ai-usage-menu.sql
sql agent_upgrade -e "INSERT INTO sys_role_menu (role_id,menu_id) SELECT 9903,id FROM sys_menu WHERE route_path='/ai/usage'"
legacy_usage_id="$(sql agent_upgrade -e "SELECT id FROM sys_menu WHERE route_path='/ai/usage'")"
cmp sql/upgrade-20261221-ai-automation-center.sql "$ai_migrations/V2026122101__ai_automation_center.sql"
cmp sql/upgrade-20261221-ai-team-handoff.sql "$ai_migrations/V2026122102__ai_team_handoff.sql"
cmp sql/upgrade-20261223-ai-model-status.sql "$ai_migrations/V2026122304__ai_model_status.sql"
cmp sql/upgrade-20261220-ai-bot-github.sql "$ai_migrations/V2026122004__ai_bot_github.sql"
cmp sql/upgrade-20261220-ai-bot-identity.sql "$ai_migrations/V2026122003__ai_bot_identity.sql"
cmp sql/upgrade-20261220-ai-agent-creation.sql "$ai_migrations/V2026122002__ai_agent_creation.sql"
cmp sql/upgrade-20261220-ai-chat-retry.sql "$ai_migrations/V2026122001__ai_chat_retry.sql"
cmp sql/upgrade-20261218-ai-mcp-timeout.sql "$ai_migrations/V2026121805__ai_mcp_timeout.sql"
cmp sql/upgrade-20261218-ai-mcp-trace.sql "$ai_migrations/V2026121809__ai_mcp_trace.sql"
cmp sql/upgrade-20261218-ai-mcp-verification-auth.sql "$ai_migrations/V2026121808__ai_mcp_verification_auth.sql"
cmp sql/upgrade-20261218-ai-mcp-public-read.sql "$ai_migrations/V2026121807__ai_mcp_public_read.sql"
cmp sql/upgrade-20261218-ai-tool-approval.sql "$ai_migrations/V2026121806__ai_tool_approval.sql"
cmp sql/upgrade-20261218-ai-mcp-agent.sql "$ai_migrations/V2026121804__ai_mcp_agent.sql"
cmp sql/upgrade-20261218-ai-mcp-service.sql "$ai_migrations/V2026121803__ai_mcp_service.sql"
cmp sql/upgrade-20261218-ai-mcp-tool.sql "$ai_migrations/V2026121802__ai_mcp_tool.sql"
cmp sql/upgrade-20261218-ai-personal-assistant.sql "$ai_migrations/V2026121801__ai_personal_assistant.sql"
cmp sql/upgrade-20261217-ai-experience-plus.sql "$ai_migrations/V2026121716__ai_experience_plus.sql"
cmp sql/upgrade-20261217-ai-cost-budget.sql "$ai_migrations/V2026121715__ai_cost_budget.sql"
cmp sql/upgrade-20261217-ai-evaluation-release.sql "$ai_migrations/V2026121714__ai_evaluation_release.sql"
cmp sql/upgrade-20261217-ai-evaluation-plus.sql "$ai_migrations/V2026121710__ai_evaluation_plus.sql"
cmp sql/upgrade-20261217-ai-evaluation.sql "$ai_migrations/V2026121709__ai_evaluation.sql"
cmp sql/upgrade-20261217-ai-task-detail.sql "$ai_migrations/V2026121708__ai_task_detail.sql"
cmp sql/upgrade-20261217-ai-task-center.sql "$ai_migrations/V2026121707__ai_task_center.sql"
cmp sql/upgrade-20261217-ai-application.sql "$ai_migrations/V2026121706__ai_application.sql"
cmp sql/upgrade-20261217-ai-memory-reply.sql "$ai_migrations/V2026121705__ai_memory_reply.sql"
cmp sql/upgrade-20261217-ai-menu-groups.sql "$ai_migrations/V2026121704__ai_menu_groups.sql"
for pass in 1 2; do
    for script in "$migrations/V2026120803__agent_approved_operations.sql" \
        sql/upgrade-20261209-agent-tool-approval-resume.sql sql/upgrade-20261209-agent-long-tasks.sql \
        sql/upgrade-20261209-agent-task-in-flight.sql sql/upgrade-20261209-agent-execution-profile.sql \
        sql/upgrade-20261209-agent-run-step-error-column.sql "$ai_migrations/V2026120907__agent_task_deadlines.sql" \
        sql/upgrade-20261216-agent-skills.sql sql/upgrade-20261216-skill-center.sql sql/upgrade-20261216-tenant-skills.sql \
        sql/upgrade-20261216-agent-capabilities.sql sql/upgrade-20261216-agent-knowledge.sql sql/upgrade-20261216-bot-pilot.sql sql/upgrade-20261216-schedule-execution.sql \
        sql/upgrade-20261217-bot-reports.sql sql/upgrade-20261217-ai-memory.sql sql/upgrade-20261217-ai-experience.sql \
        sql/upgrade-20261217-ai-menu-groups.sql sql/upgrade-20261217-ai-memory-reply.sql sql/upgrade-20261217-ai-application.sql \
        sql/upgrade-20261217-ai-task-center.sql sql/upgrade-20261217-ai-task-detail.sql sql/upgrade-20261217-ai-evaluation.sql \
        sql/upgrade-20261217-ai-evaluation-plus.sql sql/upgrade-20261217-ai-evaluation-release.sql \
        sql/upgrade-20261217-ai-cost-budget.sql sql/upgrade-20261217-ai-experience-plus.sql sql/upgrade-20261218-ai-personal-assistant.sql sql/upgrade-20261218-ai-mcp-tool.sql sql/upgrade-20261218-ai-mcp-service.sql sql/upgrade-20261218-ai-mcp-agent.sql sql/upgrade-20261218-ai-mcp-timeout.sql \
        sql/upgrade-20261218-ai-tool-approval.sql sql/upgrade-20261218-ai-mcp-public-read.sql sql/upgrade-20261218-ai-mcp-verification-auth.sql sql/upgrade-20261218-ai-mcp-trace.sql sql/upgrade-20261220-ai-chat-retry.sql sql/upgrade-20261220-ai-agent-creation.sql sql/upgrade-20261220-ai-bot-identity.sql sql/upgrade-20261220-ai-bot-github.sql sql/upgrade-20261221-ai-automation-center.sql \
        sql/upgrade-20261221-ai-team-handoff.sql sql/upgrade-20261223-ai-model-status.sql; do
        sql agent_upgrade < "$script"
    done
done

assert_sql() {
    local database="$1" expected="$2" actual
    actual="$(sql "$database" -e "$3")"
    if [[ "$actual" != "$expected" ]]; then
        printf '%s 验证失败。期望 %s，得到 %s\n' "$database" "$expected" "$actual" >&2
        exit 1
    fi
}

assert_sql agent_upgrade 0 "SELECT COUNT(*) FROM ai_agent_run WHERE retry_of_run_id IS NOT NULL"
assert_sql agent_upgrade 1 "SELECT COUNT(*) FROM ai_agent_team WHERE team_code='legacy-team' AND tenant_id=7 AND task_plan IS NULL AND supervisor_prompt='原调度规则'"
sql agent_upgrade <<'SQL'
UPDATE ai_agent_team SET task_plan='{"rules":[{"agentId":1,"deliverable":"汇总","inputAgentIds":[]}]}' WHERE team_code='legacy-team' AND tenant_id=7;
SQL
sql agent_upgrade < "$ai_migrations/V2026122102__ai_team_handoff.sql"
assert_sql agent_upgrade '汇总' "SELECT task_plan->>'$.rules[0].deliverable' FROM ai_agent_team WHERE team_code='legacy-team' AND tenant_id=7"
for database in agent_fresh agent_upgrade; do
    assert_sql "$database" 1 "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_agent_team' AND COLUMN_NAME='task_plan' AND DATA_TYPE='json' AND IS_NULLABLE='YES'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM ai_agent_config WHERE creation_template IS NOT NULL"
    sql "$database" -e "INSERT INTO ai_agent_config(agent_code,agent_name,graph_key,creation_template) VALUES ('wizard-test','向导测试','conversational-assistant','meeting')"
    sql "$database" < "$ai_migrations/V2026122002__ai_agent_creation.sql"
    assert_sql "$database" meeting "SELECT creation_template FROM ai_agent_config WHERE agent_code='wizard-test'"
    sql "$database" -e "DELETE FROM ai_agent_config WHERE agent_code='wizard-test'"
    sql "$database" -e "INSERT INTO ai_agent_run(id,user_id,tenant_id,retry_of_run_id) VALUES (91011,71,7,NULL),(91012,71,7,91011)"
    sql "$database" < "$ai_migrations/V2026122001__ai_chat_retry.sql"
    sql "$database" -e "INSERT IGNORE INTO ai_agent_run(user_id,tenant_id,retry_of_run_id) VALUES (71,7,91011)"
    assert_sql "$database" '1:91012' "SELECT CONCAT(COUNT(*),':',MIN(id)) FROM ai_agent_run WHERE retry_of_run_id=91011"
    sql "$database" -e "DELETE FROM ai_agent_run WHERE id IN (91011,91012)"
done
assert_sql agent_upgrade legacy-error 'SELECT `error` FROM ai_agent_run_step WHERE run_id=101 AND tenant_id=7'
assert_sql agent_upgrade '201:1' "SELECT CONCAT(todo_id,':',legacy_unverified) FROM ai_agent_approval_resume WHERE run_id=101 AND status='QUEUED'"
assert_sql agent_upgrade 'FAILED:1:第 1 章' "SELECT CONCAT(status,':',completed_count,':',JSON_UNQUOTE(JSON_EXTRACT(checkpoint_json,'$.chapters[0]'))) FROM ai_agent_task WHERE id=301 AND active_key IS NULL"

# 按路径校验分组与顺序，兼容旧版自增编号。比较新库与旧库的页面及操作授权边界。
for database in agent_fresh agent_upgrade; do
    assert_sql "$database" '个人助手,应用中心,任务中心,智能对话,人工待办,智能体与自动化,知识与技能,运行监控,平台设置' \
        "SELECT GROUP_CONCAT(menu_name ORDER BY sort_order) FROM sys_menu WHERE parent_id=300"
    assert_sql "$database" '1:1' "SELECT CONCAT(COUNT(*),':',MIN(r.role_id)) FROM sys_role_menu r JOIN sys_menu m ON m.id=r.menu_id WHERE m.route_path='/ai/application' AND m.permission='ai:application:query'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission='ai:application:query'"
    # 6B / 6B+ 不自动开通外部服务，仅内置平台角色获得五项权限。
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_mcp_service'
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_mcp_setting'
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_mcp_call'
    assert_sql "$database" 4 "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='idx_mcp_run'"
    sql "$database" -e "INSERT INTO ai_mcp_call(tenant_id,user_id,request_key,tool_code,result_code) VALUES(7,71,'legacy-trace','MCP_AGENT','SUCCESS')"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_mcp_call WHERE run_id IS NULL AND trace_json IS NULL"
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_bot_identity'
    sql "$database" -e "INSERT INTO ai_bot_identity(tenant_id,identity_name,daily_limit,bindings_json,create_by,update_by) VALUES(7,'pilot',3,'[]',71,71)"
    sql "$database" -e "INSERT INTO ai_mcp_call(tenant_id,user_id,request_key,tool_code,result_code,bot_identity_id,bot_revision,budget_date,create_by)
        SELECT tenant_id,0,'bot-pending','MCP_BOT','PENDING',id,revision,'2026-12-20',71 FROM ai_bot_identity WHERE tenant_id=7 AND identity_name='pilot'"
    sql "$database" < "$ai_migrations/V2026122003__ai_bot_identity.sql"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_mcp_call c JOIN ai_bot_identity i ON c.bot_identity_id=i.id AND c.tenant_id=i.tenant_id
        WHERE c.user_id=0 AND c.create_by=71 AND c.bot_revision=1 AND c.budget_date='2026-12-20' AND c.result_code='PENDING'"
    sql "$database" -e "UPDATE ai_mcp_call SET bot_execution_id=11,remote_tool='list_issues' WHERE request_key='bot-pending'"
    sql "$database" < "$ai_migrations/V2026122004__ai_bot_github.sql"
    sql "$database" -e "INSERT IGNORE INTO ai_mcp_call(tenant_id,user_id,request_key,tool_code,result_code,bot_execution_id,remote_tool)
        VALUES (7,0,'duplicate-attempt','MCP_BOT','PENDING',11,'list_issues')"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_mcp_call WHERE tenant_id=7 AND bot_execution_id=11"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_mcp_call WHERE request_key='legacy-trace' AND bot_execution_id IS NULL"
    sql "$database" -e "DELETE FROM ai_mcp_call WHERE request_key='bot-pending'"
    assert_sql "$database" '0:3' "SELECT CONCAT(enabled,':',daily_limit) FROM ai_bot_identity WHERE tenant_id=7 AND identity_name='pilot'"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_mcp_call WHERE bot_identity_id IS NULL AND bot_revision IS NULL AND budget_date IS NULL"
    assert_sql "$database" 4 "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='idx_mcp_bot_budget'"
    assert_sql "$database" '1:1' "SELECT CONCAT(COUNT(*),':',MIN(r.role_id)) FROM sys_role_menu r JOIN sys_menu m ON m.id=r.menu_id WHERE m.permission='ai:bot:identity'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission='ai:bot:identity'"
    sql "$database" -e "DELETE FROM ai_bot_identity WHERE tenant_id=7 AND identity_name='pilot'"
    sql "$database" -e "UPDATE ai_mcp_call SET run_id=101, trace_json='{}' WHERE request_key='legacy-trace'"
    sql "$database" < "$ai_migrations/V2026121809__ai_mcp_trace.sql"
    assert_sql "$database" 101 "SELECT run_id FROM ai_mcp_call WHERE request_key='legacy-trace' AND trace_json='{}'"
    sql "$database" -e "DELETE FROM ai_mcp_call WHERE request_key='legacy-trace'"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='remote_tool' AND IS_NULLABLE='YES'"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='timeout_detail' AND IS_NULLABLE='YES'"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='timeout_seconds' AND IS_NULLABLE='YES'"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='public_repository_id' AND IS_NULLABLE='YES' AND COLUMN_DEFAULT IS NULL"
    # 新服务不继承免审批资格。重跑升级脚本不得清空管理员已开启的仓库绑定。
    sql "$database" -e "INSERT INTO ai_mcp_service(tenant_id,service_code,display_name,endpoint) VALUES(7,'PUBLIC_READ_TEST','测试','https://example.org/mcp')"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_mcp_service WHERE service_code='PUBLIC_READ_TEST' AND public_repository_id IS NULL AND is_verification_authenticated=0"
    sql "$database" -e "UPDATE ai_mcp_service SET public_repository_id=901, is_verification_authenticated=1 WHERE service_code='PUBLIC_READ_TEST'"
    sql "$database" < "$ai_migrations/V2026121807__ai_mcp_public_read.sql"
    sql "$database" < "$ai_migrations/V2026121808__ai_mcp_verification_auth.sql"
    assert_sql "$database" 1 "SELECT is_verification_authenticated FROM ai_mcp_service WHERE service_code='PUBLIC_READ_TEST'"
    assert_sql "$database" 901 "SELECT public_repository_id FROM ai_mcp_service WHERE service_code='PUBLIC_READ_TEST'"
    sql "$database" -e "DELETE FROM ai_mcp_service WHERE service_code='PUBLIC_READ_TEST'"
    assert_sql "$database" 7 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ai_mcp_tool' AND deleted=0"
    assert_sql "$database" 13 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ai_mcp_result'"
    assert_sql "$database" '调用成功' "SELECT dict_label FROM sys_dict_data WHERE dict_type='ai_mcp_result' AND dict_value='SUCCESS' AND deleted=0"
    assert_sql "$database" '7:1' "SELECT CONCAT(COUNT(*),':',MAX(r.role_id)) FROM sys_role_menu r JOIN sys_menu m ON m.id=r.menu_id WHERE m.permission LIKE 'ai:mcp:%'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission LIKE 'ai:mcp:%'"
    # 6A 不继承任何应用偏好。同号运行和回复可各自选用，但同一轮不能重复附加。
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_assistant_setting'
    sql "$database" -e "INSERT INTO ai_assistant_setting(tenant_id,user_id,target_key) VALUES(7,71,'agent:1'),(8,71,NULL);
        INSERT IGNORE INTO ai_assistant_method_use(tenant_id,user_id,method_id,method_epoch,run_id,reply_id)
        VALUES(7,71,8,0,92,NULL),(7,71,8,0,NULL,92),(7,71,9,0,92,NULL);"
    sql "$database" < "$ai_migrations/V2026121801__ai_personal_assistant.sql"
    assert_sql "$database" '2:1' "SELECT CONCAT(COUNT(*),':',COUNT(target_key)) FROM ai_assistant_setting"
    assert_sql "$database" 2 "SELECT COUNT(*) FROM ai_assistant_method_use"
    assert_sql "$database" '1:1' "SELECT CONCAT(COUNT(*),':',MIN(r.role_id)) FROM sys_role_menu r JOIN sys_menu m ON m.id=r.menu_id WHERE m.route_path='/ai/assistant' AND m.permission='ai:assistant:query'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission='ai:assistant:query'"
    assert_sql "$database" 3 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ai_application_category'"
    assert_sql "$database" '1:1' "SELECT CONCAT(COUNT(*),':',MIN(r.role_id)) FROM sys_role_menu r JOIN sys_menu m ON m.id=r.menu_id WHERE m.route_path='/ai/task-center' AND m.permission='ai:task-center:query'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission='ai:task-center:query'"
    assert_sql "$database" 14 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN ('ai_task_source','ai_task_state')"
    sql "$database" -e "INSERT INTO ai_agent_run(id,user_id,tenant_id,parent_task_id) VALUES(8801,71,7,1001)"
    # 验证重新部署保留事件、事务回滚不留痕、心跳及迟到的条件更新不制造进度。
    sql "$database" < "$ai_migrations/V2026121708__ai_task_detail.sql"
    # 重复部署保留租户已提交的样本和评测修订，菜单和按钮只授予内置平台角色。
    sql "$database" -e "INSERT INTO ai_evaluation_set(tenant_id,series_key,revision,name,scenario,sample_count,content,fingerprint,create_by) VALUES (7,'test',1,'测试','WORKFLOW',1,'{}','abc',71)"
    sql "$database" < "$ai_migrations/V2026121709__ai_evaluation.sql"
    assert_sql "$database" 2 "SELECT COUNT(*) FROM information_schema.columns WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_evaluation_item' AND COLUMN_NAME IN ('judge_json','judge_until')"
    sql "$database" < "$ai_migrations/V2026121710__ai_evaluation_plus.sql"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_evaluation_set WHERE tenant_id=7 AND series_key='test'"
    # 业务场景由已部署 Agent 提供，安装脚本不再创建场景字典。
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_dict_type WHERE dict_type='ai_evaluation_scenario'"
    assert_sql "$database" 18 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type LIKE 'ai_evaluation_%' AND deleted=0"
    assert_sql "$database" '8:1' "SELECT CONCAT(COUNT(*),':',MAX(r.role_id)) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE m.permission LIKE 'ai:evaluation:%'"
    # 两种安装路径默认不启用限额，重复升级不能清空预算或重置存量单价生效时间。
    assert_sql "$database" 0 "SELECT COUNT(*) FROM ai_cost_call"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM ai_cost_period"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM ai_cost_budget"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM ai_model_config WHERE price_time IS NULL"
    sql "$database" -e "INSERT INTO ai_cost_budget(tenant_id,model_id,amount,warning_percent,is_hard,revision) VALUES(7,0,10,80,1,1);
        UPDATE ai_model_config SET price_time='2026-12-17 10:00:00' ORDER BY id LIMIT 1"
    sql "$database" < "$ai_migrations/V2026121715__ai_cost_budget.sql"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_cost_budget WHERE tenant_id=7 AND model_id=0 AND amount=10 AND is_hard=1"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_model_config WHERE price_time='2026-12-17 10:00:00'"
    assert_sql "$database" 19 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type LIKE 'ai_cost_%' AND deleted=0"
    assert_sql "$database" '5:1' "SELECT CONCAT(COUNT(*),':',MAX(r.role_id)) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE m.permission LIKE 'ai:cost:%'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission LIKE 'ai:cost:%'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission LIKE 'ai:evaluation:%'"
    assert_sql "$database" 10 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ai_task_event_kind' AND deleted=0"
    assert_sql "$database" 11 "SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND TRIGGER_NAME LIKE 'ai_task_event_%'"
    sql "$database" <<'SQL'
START TRANSACTION;
UPDATE ai_agent_run SET status='FAILED' WHERE id=8801;
ROLLBACK;
UPDATE ai_agent_run SET heartbeat_time=NOW(),current_step='模型调用' WHERE id=8801;
INSERT INTO ai_agent_task (id,tenant_id,user_id,task_type,scope_key,subject_key,title,total_count,input_json)
VALUES (8801,7,71,'test','test','test','合成任务',3,'{}');
UPDATE ai_agent_task SET status='RUNNING',message='开始' WHERE id=8801;
UPDATE ai_agent_task SET heartbeat_time=NOW() WHERE id=8801;
UPDATE ai_agent_task SET completed_count=1 WHERE id=8801;
UPDATE ai_agent_task SET status='FAILED' WHERE id=8801;
UPDATE ai_agent_task SET status='QUEUED' WHERE id=8801;
UPDATE ai_agent_task SET status='CANCELLED' WHERE id=8801;
INSERT INTO ai_agent_todo (id,run_id,title,tenant_id) VALUES (8801,8801,'确认',7);
UPDATE ai_agent_todo SET status='APPROVED',handle_comment='意见不可进入时间线' WHERE id=8801;
UPDATE ai_agent_run SET status='WAITING_APPROVAL' WHERE id=8801;
UPDATE ai_agent_run SET status='RUNNING' WHERE id=8801;
UPDATE ai_agent_run SET status='CANCELLED' WHERE id=8801;
UPDATE ai_agent_run SET status='SUCCEEDED' WHERE id=8801 AND status='RUNNING';
SQL
    assert_sql "$database" 'SUBMIT,STATE,PROGRESS,STATE,RETRY,STATE' \
        "SELECT GROUP_CONCAT(event_kind ORDER BY id) FROM ai_task_event WHERE tenant_id=7 AND source_type='TASK' AND source_id=8801"
    assert_sql "$database" 'PENDING,APPROVED' \
        "SELECT GROUP_CONCAT(event_kind ORDER BY id) FROM ai_task_event WHERE tenant_id=7 AND source_type='TODO' AND source_id=8801 AND stage IS NULL"
    assert_sql "$database" 'SUBMIT:RUNNING,STATE:WAITING_APPROVAL,RESUME:RUNNING,STATE:CANCELLED' \
        "SELECT GROUP_CONCAT(CONCAT(event_kind,':',state) ORDER BY id) FROM ai_task_event WHERE tenant_id=7 AND source_type='RUN' AND source_id=8801"
    sql "$database" < "$ai_migrations/V2026121707__ai_task_center.sql"
    assert_sql "$database" 1001 "SELECT parent_task_id FROM ai_agent_run WHERE id=8801"
    sql "$database" -e "INSERT INTO ai_application_preference(tenant_id,user_id,app_key,favorite_time) VALUES(7,71,'agent:1',NOW()),(7,72,'agent:1',NULL),(8,71,'agent:1',NULL)"
    sql "$database" < "$ai_migrations/V2026121706__ai_application.sql"
    assert_sql "$database" '3:1' "SELECT CONCAT(COUNT(*),':',COUNT(favorite_time)) FROM ai_application_preference"
    assert_sql "$database" '1:1' "SELECT CONCAT(COUNT(*),':',MIN(r.role_id)) FROM sys_role_menu r JOIN sys_menu m ON r.menu_id=m.id WHERE m.route_path='/ai/automation-center' AND m.permission='ai:automation:query' AND m.component_path='/views/ai/automation-center/index'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON p.menu_id=m.id WHERE m.permission='ai:automation:query'"
    assert_sql "$database" 'AGENT,TEAM,BOT' "SELECT GROUP_CONCAT(dict_value ORDER BY dict_sort) FROM sys_dict_data WHERE dict_type='ai_automation_kind' AND deleted=0"
    assert_sql "$database" '0:停用:info,1:启用:primary' "SELECT GROUP_CONCAT(CONCAT_WS(':',dict_value,dict_label,list_class) ORDER BY dict_value) FROM sys_dict_data WHERE dict_type='ai_model_status' AND status=1 AND deleted=0"
    assert_sql "$database" '0:未探测:warning,1:正常:success,2:异常:danger' "SELECT GROUP_CONCAT(CONCAT_WS(':',dict_value,dict_label,list_class) ORDER BY dict_value) FROM sys_dict_data WHERE dict_type='ai_model_health_status' AND status=1 AND deleted=0"
    assert_sql "$database" 'AI 自动化中心,智能体管理,智能体团队,定时任务,BOT 巡检,MCP 工具' \
        "SELECT GROUP_CONCAT(menu_name ORDER BY sort_order) FROM sys_menu WHERE parent_id=(SELECT id FROM sys_menu WHERE route_path='/ai/automation')"
    assert_sql "$database" '310,357,350' "SELECT GROUP_CONCAT(id ORDER BY sort_order) FROM sys_menu WHERE parent_id=381"
    assert_sql "$database" '运行历史,用量统计,评测中心,成本与预算' "SELECT GROUP_CONCAT(menu_name ORDER BY sort_order) FROM sys_menu WHERE parent_id=382"
    assert_sql "$database" '模型配置,SQL 白名单' "SELECT GROUP_CONCAT(menu_name ORDER BY sort_order) FROM sys_menu WHERE parent_id=383"
    assert_sql "$database" 4 "SELECT COUNT(*) FROM sys_role_menu r JOIN sys_menu m ON m.id=r.menu_id WHERE r.role_id=1 AND m.parent_id=300 AND m.menu_type=0 AND m.permission IS NULL"
done
sql agent_upgrade -e "DELETE FROM sys_role_menu WHERE menu_id IN (SELECT id FROM sys_menu WHERE permission='ai:automation:query')"
sql agent_upgrade < "$ai_migrations/V2026122101__ai_automation_center.sql"
assert_sql agent_upgrade 0 "SELECT COUNT(*) FROM sys_role_menu r JOIN sys_menu m ON m.id=r.menu_id WHERE m.permission='ai:automation:query'"
assert_sql agent_upgrade '我的资料:0' "SELECT CONCAT(menu_name,':',visible) FROM sys_menu WHERE id=310"
assert_sql agent_upgrade 0 'SELECT COUNT(*) FROM sys_role_menu WHERE menu_id IN (380,385,386)'
assert_sql agent_upgrade '/ai/agent/config,/ai/automation' "SELECT GROUP_CONCAT(route_path ORDER BY route_path) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE r.role_id=9901"
assert_sql agent_upgrade 336 'SELECT menu_id FROM sys_role_menu WHERE role_id=9902'
assert_sql agent_upgrade '310,334,381,382' 'SELECT GROUP_CONCAT(menu_id ORDER BY menu_id) FROM sys_tenant_package_menu WHERE tenant_package_id=9901'
assert_sql agent_upgrade "382,$legacy_usage_id" 'SELECT GROUP_CONCAT(menu_id ORDER BY menu_id) FROM sys_role_menu WHERE role_id=9903'

# 未安装旧版用量统计的库只补登记页面，不为已有角色或套餐新增查询权限。
sql agent_upgrade -e "DELETE FROM sys_role_menu WHERE menu_id=$legacy_usage_id; DELETE FROM sys_menu WHERE id=$legacy_usage_id"
sql agent_upgrade < "$ai_migrations/V2026121704__ai_menu_groups.sql"
assert_sql agent_upgrade 1 "SELECT COUNT(*) FROM sys_menu WHERE parent_id=382 AND permission='ai:usage:query'"
assert_sql agent_upgrade 0 "SELECT COUNT(*) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE m.permission='ai:usage:query'"

# 两条安装路径默认不绑定技能，重复升级须保留已配置的版本与顺序。
for database in agent_fresh agent_upgrade; do
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_agent_config WHERE skill_bindings IS NOT NULL'
    sql "$database" < "$ai_migrations/V2026121602__skill_center.sql"
    sql "$database" < "$ai_migrations/V2026121603__tenant_skills.sql"
    # 仅角色 1 有授权入口。重复升级不能清除显式禁用，也不能给既有用户绑定文档。
    # 3A+ 重放迁移不得改写旧 Cron、最近运行和队列尝试。相同窗口只能有一条首轮尝试。
    sql "$database" <<'SQL'
INSERT INTO ai_agent_job(id,tenant_id,job_name,agent_code,cron_expression,last_run_id)
VALUES (1,7,'旧任务','legacy','0 0 9 * * ?',801);
INSERT IGNORE INTO ai_agent_job_execution(tenant_id,job_id,requester_id,window_time,attempt_no,trigger_type,state,deadline_time)
VALUES (7,1,0,'2026-12-16 09:00:00',1,'SCHEDULE','QUEUED',NOW()),
       (7,1,0,'2026-12-16 09:00:00',1,'SCHEDULE','QUEUED',NOW()),
       (7,1,71,'2026-12-16 09:00:00',2,'RETRY','RUNNING',NOW());
SQL
    sql "$database" < "$ai_migrations/V2026121607__schedule_execution.sql"
    assert_sql "$database" '0 0 9 * * ?:801' "SELECT CONCAT(cron_expression,':',last_run_id) FROM ai_agent_job WHERE id=1"
    assert_sql "$database" 2 "SELECT COUNT(*) FROM ai_agent_job_execution WHERE tenant_id=7 AND job_id=1"
    assert_sql "$database" 10 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN ('ai_job_trigger','ai_job_execution_state')"
    # 3A 重跑保留原岗位、尝试和已预留额度，不自动创建任何人的巡检。
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_bot'
    sql "$database" <<'SQL'
INSERT INTO ai_bot(id,tenant_id,owner_id,template_code,bot_name,first_time,interval_hours,daily_limit)
VALUES (1,7,71,'workflow-backlog-inspection','流程巡检','09:30',24,3);
INSERT INTO ai_bot_execution(tenant_id,bot_id,owner_id,window_time,attempt_no,trigger_type,revision,state,
    budget_day,budget_state,daily_limit,deadline_time)
VALUES (7,1,71,NOW(),1,'MANUAL',1,'QUEUED',CURRENT_DATE,'RESERVED',3,NOW());
SQL
    sql "$database" < "$ai_migrations/V2026121606__bot_pilot.sql"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM ai_bot b JOIN ai_bot_execution e ON e.bot_id=b.id AND e.tenant_id=b.tenant_id
        WHERE b.identity_id IS NULL AND b.identity_revision IS NULL AND e.identity_id IS NULL AND e.identity_revision IS NULL"
    assert_sql "$database" 'PAUSED:RESERVED' "SELECT CONCAT(b.state,':',e.budget_state) FROM ai_bot b JOIN ai_bot_execution e ON e.bot_id=b.id AND e.tenant_id=b.tenant_id"
    assert_sql "$database" 8 "SELECT COUNT(*) FROM sys_menu m JOIN sys_role_menu r ON m.id=r.menu_id WHERE r.role_id=1 AND m.permission LIKE 'ai:bot:%'"
    assert_sql "$database" 14 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN ('ai_bot_state','ai_bot_execution_state','ai_bot_trigger','ai_bot_budget_state')"
    # 3B 不为旧岗位提审。相同来源、相同接收人只有一个事件，重放迁移不能清除规则或投递凭据。
    assert_sql "$database" 0 'SELECT (SELECT COUNT(*) FROM ai_bot_report_rule) + (SELECT COUNT(*) FROM ai_bot_report)'
    sql "$database" <<'SQL'
INSERT INTO ai_bot_report_rule(bot_id,tenant_id,enabled,reviewer_id,recipient_id,threshold,escalation_id)
VALUES (1,7,1,72,73,10,74);
INSERT IGNORE INTO ai_bot_report(tenant_id,bot_id,execution_id,revision,event_type,owner_id,reviewer_id,recipient_id,draft_hash,approval_run_id,delivered_time)
VALUES (7,1,10,1,'MANUAL',71,72,73,SHA2('draft',256),901,NOW()),
       (7,1,10,1,'MANUAL',71,72,73,SHA2('draft',256),902,NULL);
SQL
    sql "$database" < "$ai_migrations/V2026121701__bot_reports.sql"
    assert_sql "$database" '1:10:74' "SELECT CONCAT(enabled,':',threshold,':',escalation_id) FROM ai_bot_report_rule WHERE tenant_id=7 AND bot_id=1"
    assert_sql "$database" '1:1:901' "SELECT CONCAT(COUNT(*),':',COUNT(delivered_time),':',MIN(approval_run_id)) FROM ai_bot_report"
    assert_sql "$database" 10 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN ('ai_bot_report_event','ai_bot_report_state')"
    assert_sql "$database" '3:1:1' "SELECT CONCAT(COUNT(*),':',MIN(role_id),':',MAX(role_id)) FROM sys_role_menu WHERE menu_id BETWEEN 371 AND 373"
    assert_sql "$database" 0 'SELECT COUNT(*) FROM sys_tenant_package_menu WHERE menu_id BETWEEN 371 AND 373'
    # 4A 旧用户不默认开启。开关按用户和租户独立保存，重复升级不得改写正文或采纳来源。
    assert_sql "$database" 0 'SELECT (SELECT COUNT(*) FROM ai_memory_setting)+(SELECT COUNT(*) FROM ai_memory)+(SELECT COUNT(*) FROM ai_memory_audit)'
    sql "$database" <<'SQL'
INSERT INTO ai_memory_setting(tenant_id,user_id,is_enabled,revision) VALUES(7,71,1,1),(8,71,0,2);
INSERT INTO ai_memory(tenant_id,user_id,scope_type,content,expire_time) VALUES(7,71,'PERSONAL','先给结论',NOW() + INTERVAL 1 DAY);
INSERT INTO ai_memory_audit(tenant_id,user_id,action_type,memory_id,revision,run_id) VALUES(7,71,'RECALL',1,1,901);
SQL
    sql "$database" < "$ai_migrations/V2026121702__ai_memory.sql"
    assert_sql "$database" '1,0' "SELECT GROUP_CONCAT(is_enabled ORDER BY tenant_id) FROM ai_memory_setting WHERE user_id=71"
    assert_sql "$database" '先给结论' 'SELECT m.content FROM ai_memory m JOIN ai_memory_audit a ON a.memory_id=m.id AND a.tenant_id=m.tenant_id AND a.revision=m.revision WHERE a.run_id=901'
    # 手动偏好、普通回复与 Agent 运行可独立追溯，同号来源在重跑迁移后也不能混淆。
    sql "$database" <<'SQL'
INSERT INTO ai_memory(tenant_id,user_id,scope_type,content,source_run_id,source_reply_id,expire_time)
VALUES(7,71,'PERSONAL','按表格展示',902,NULL,NOW() + INTERVAL 1 DAY),
      (7,71,'PERSONAL','用中文答复',NULL,902,NOW() + INTERVAL 1 DAY);
SQL
    sql "$database" < "$ai_migrations/V2026121705__ai_memory_reply.sql"
    assert_sql "$database" '0:0,902:0,0:902' "SELECT GROUP_CONCAT(CONCAT(COALESCE(source_run_id,0),':',COALESCE(source_reply_id,0)) ORDER BY id) FROM ai_memory"
    assert_sql "$database" 8 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN ('ai_memory_scope','ai_memory_action')"
    assert_sql "$database" '2:1:1' "SELECT CONCAT(COUNT(*),':',MIN(role_id),':',MAX(role_id)) FROM sys_role_menu WHERE menu_id BETWEEN 374 AND 375"
    assert_sql "$database" 0 'SELECT COUNT(*) FROM sys_tenant_package_menu WHERE menu_id BETWEEN 374 AND 375'
    # 4B 不导入历史运行。模拟一次提交和重复提交，升级后应保留唯一的原始记录。
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_experience'
    sql "$database" <<'SQL'
INSERT IGNORE INTO ai_experience(tenant_id,run_id,user_id,title,description,instructions,fingerprint)
VALUES(7,901,71,'经验样例','脱敏场景','核对证据',REPEAT('a',64)),(7,901,71,'重复','其他','其他',REPEAT('b',64));
SQL
    sql "$database" < "$ai_migrations/V2026121703__ai_experience.sql"
    sql "$database" < "$ai_migrations/V2026121716__ai_experience_plus.sql"
    assert_sql "$database" 0 'SELECT (SELECT COUNT(*) FROM ai_personal_method)+(SELECT COUNT(*) FROM ai_experience_contribution)+(SELECT COUNT(*) FROM ai_experience_copy)'
    assert_sql "$database" 7 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ai_contribution_state'"
    assert_sql "$database" '6:1' "SELECT CONCAT(COUNT(*),':',MAX(role_id)) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE m.permission LIKE 'ai:experience:%'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM sys_tenant_package_menu p JOIN sys_menu m ON m.id=p.menu_id WHERE m.permission LIKE 'ai:experience:%'"
    assert_sql "$database" 1 "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='ai_experience' AND index_name='idx_experience_skill' AND column_name='skill_id' AND non_unique=1"
    assert_sql "$database" '1:经验样例:PENDING' "SELECT CONCAT(COUNT(*),':',MIN(title),':',MIN(state)) FROM ai_experience"
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_tenant_skill'
    assert_sql "$database" 7 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN ('ai_experience_state','ai_experience_reason')"
    assert_sql "$database" '2:1:1' "SELECT CONCAT(COUNT(*),':',MIN(role_id),':',MAX(role_id)) FROM sys_role_menu WHERE menu_id IN (376,377)"
    assert_sql "$database" 0 'SELECT COUNT(*) FROM sys_tenant_package_menu WHERE menu_id IN (376,377)'
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_agent_access'
    # 6D 不为历史待办生成复用授权。字典与覆盖索引在初始化和重复迁移后均只存在一份。
    assert_sql "$database" 0 'SELECT COUNT(*) FROM ai_agent_todo WHERE approval_scope IS NOT NULL'
    assert_sql "$database" 5 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ai_tool_approval' AND deleted=0"
    assert_sql "$database" 4 "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ai_agent_todo' AND INDEX_NAME='idx_agent_approval_scope'"
    sql "$database" -e "INSERT INTO ai_agent_access(tenant_id,agent_id,user_id,grants_json) VALUES(7,1,0,JSON_ARRAY())"
    assert_sql "$database" 1 'SELECT COUNT(*) FROM ai_agent_access WHERE approval_json IS NULL'
    # 首次安装与旧库升级均须只给角色 1 增加单独的模型试跑权限，模块迁移重复执行不新增关联。
    for pass in 1 2; do
        assert_sql "$database" '1:331:1' "SELECT CONCAT(COUNT(*),':',MIN(m.parent_id),':',MIN(r.role_id)) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE m.permission='ai:agent:trial' AND m.deleted=0"
        assert_sql "$database" 2 "SELECT COUNT(*) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE r.role_id=1 AND m.parent_id=331 AND m.permission IN ('ai:agent:knowledge','ai:agent:tools') AND m.deleted=0"
        assert_sql "$database" 3 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type='ai_tool_risk' AND deleted=0"
        assert_sql "$database" 0 "SELECT JSON_LENGTH(grants_json) FROM ai_agent_access WHERE tenant_id=7 AND user_id=0 AND agent_id=1"
        sql "$database" < "$ai_migrations/V2026121605__agent_knowledge.sql"
        sql "$database" < "$ai_migrations/V2026121604__agent_capabilities.sql"
    done
    assert_sql "$database" 5 "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('ai_tenant_skill','ai_tenant_skill_version','ai_tenant_skill_audit','ai_skill_grant','ai_tenant_skill_binding')"
    assert_sql "$database" 7 "SELECT COUNT(*) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE r.role_id=1 AND m.permission LIKE 'ai:tenant-skill:%'"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM ai_skill_grant"
    assert_sql "$database" 0 "SELECT COUNT(*) FROM ai_tenant_skill_binding"
    # 验证同名私有版本共存，并确保重复升级保留授权、主管绑定、显式禁用和默认继承。
    sql "$database" <<'SQL'
INSERT INTO ai_tenant_skill_version(tenant_id,skill_code,skill_name,description,instructions,content_hash,
    skill_ref,version_no,state,author_id,reviewer_id)
VALUES (7,'smoke','巡检','样例','租户甲',SHA2('甲',256),'smoke@1',1,'ACTIVE',71,72),
       (8,'smoke','巡检','样例','租户乙',SHA2('乙',256),'smoke@1',1,'ACTIVE',81,82);
INSERT INTO ai_skill_grant(tenant_id,skill_ref,granted) VALUES (7,'shared@1',1);
INSERT INTO ai_tenant_skill_binding(tenant_id,team_id,agent_id,bindings)
VALUES (7,0,1,NULL),(8,0,1,'[]'),(7,5,0,'["tenant:smoke@1"]'),(7,5,1,'["platform:shared@1"]');
SQL
    sql "$database" < "$ai_migrations/V2026121603__tenant_skills.sql"
    assert_sql "$database" '租户甲,租户乙' "SELECT GROUP_CONCAT(instructions ORDER BY tenant_id) FROM ai_tenant_skill_version WHERE skill_ref='smoke@1'"
    assert_sql "$database" 7 "SELECT tenant_id FROM ai_skill_grant WHERE granted=1"
    assert_sql "$database" 'NULL,[],["tenant:smoke@1"],["platform:shared@1"]' \
        "SELECT GROUP_CONCAT(COALESCE(bindings,'NULL') ORDER BY team_id,agent_id,tenant_id) FROM ai_tenant_skill_binding"
    assert_sql "$database" 7 "SELECT COUNT(*) FROM sys_menu m JOIN sys_role_menu r ON r.menu_id=m.id WHERE r.role_id=1 AND m.permission LIKE 'ai:skill:%'"
    assert_sql "$database" 16 "SELECT COUNT(*) FROM sys_dict_data WHERE dict_type IN ('ai_skill_state','ai_skill_action')"
    assert_sql "$database" 3 "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('ai_skill','ai_skill_version','ai_skill_audit')"
    sql "$database" -e "UPDATE ai_agent_config SET skill_bindings=JSON_ARRAY('evidence-check@1','action-list@1') WHERE agent_code='conversational-assistant'"
    sql "$database" < "$ai_migrations/V2026121601__agent_skills.sql"
    assert_sql "$database" 'evidence-check@1,action-list@1' "SELECT CONCAT(skill_bindings->>'\$[0]', ',', skill_bindings->>'\$[1]') FROM ai_agent_config WHERE agent_code='conversational-assistant'"
done

# 自定义菜单占用预留编号时，汇报升级不能将不相关的按钮授权给角色 1。
sql agent_upgrade -e "DELETE FROM sys_role_menu WHERE menu_id=371; UPDATE sys_menu SET permission='custom:action' WHERE id=371"
sql agent_upgrade < sql/upgrade-20261217-bot-reports.sql
assert_sql agent_upgrade 0 'SELECT COUNT(*) FROM sys_role_menu WHERE menu_id=371'
sql agent_upgrade -e "DELETE FROM sys_role_menu WHERE menu_id=375; UPDATE sys_menu SET permission='custom:memory' WHERE id=375"
sql agent_upgrade < sql/upgrade-20261217-ai-memory.sql
assert_sql agent_upgrade 0 'SELECT COUNT(*) FROM sys_role_menu WHERE menu_id=375'

sql agent_upgrade -e "DELETE FROM sys_role_menu WHERE menu_id=377; UPDATE sys_menu SET permission='custom:experience' WHERE id=377"
sql agent_upgrade < sql/upgrade-20261217-ai-experience.sql
assert_sql agent_upgrade 0 'SELECT COUNT(*) FROM sys_role_menu WHERE menu_id=377'

# 两条安装路径使用相同列执行步骤读写、审批入队与从检查点重试。
for database in agent_fresh agent_upgrade; do
    sql "$database" <<'SQL'
START TRANSACTION;
INSERT INTO ai_agent_run(id,user_id,tenant_id,execution_profile,failure_code) VALUES (901,71,7,'{}',NULL);
INSERT INTO ai_agent_run_step(run_id,seq,node_name,step_type,`error`,tenant_id) VALUES (901,1,'decision','LLM','smoke',7);
INSERT INTO ai_agent_todo(id,run_id,title,tenant_id) VALUES (902,901,'smoke approval',7);
UPDATE ai_agent_todo SET status='APPROVED' WHERE id=902 AND status='PENDING';
INSERT INTO ai_agent_approval_resume(todo_id,run_id,tenant_id,approved) VALUES (902,901,7,1);
INSERT INTO ai_agent_task(id,tenant_id,user_id,task_type,scope_key,subject_key,title,status,total_count,
    completed_count,input_json,checkpoint_json,deadline_time,step_deadline_time)
VALUES (903,7,71,'smoke','scope','subject','smoke task','FAILED',2,1,'{}','{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP);
UPDATE ai_agent_task SET status='QUEUED',active_key='subject',deadline_time=NULL,step_deadline_time=NULL
WHERE id=903 AND tenant_id=7 AND status='FAILED';
COMMIT;
SQL
    assert_sql "$database" smoke 'SELECT `error` FROM ai_agent_run_step WHERE run_id=901 AND tenant_id=7'
    assert_sql "$database" QUEUED 'SELECT status FROM ai_agent_approval_resume WHERE todo_id=902 AND approved=1'
    assert_sql "$database" 'QUEUED:1:{}' "SELECT CONCAT(status,':',completed_count,':',checkpoint_json) FROM ai_agent_task WHERE id=903 AND deadline_time IS NULL"
done
echo 'AI MySQL 空库初始化、旧库双次迁移和运行状态校验通过'
