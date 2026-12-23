# 存量库增量升级指南

项目未引入 Flyway。全新建库执行 `sql/init*.sql` 已包含全部结构，无需本指南；已有数据库升级时，按下表**从上到下**逐个执行新增的升级脚本。

## 升级步骤

1. 备份数据库。
2. 停止旧版服务节点。
3. 按下表顺序执行尚未执行过的脚本。
4. 部署新版后端，最后更新管理端。

## 升级脚本

| 升级脚本 | 说明 |
|---------|------|
| `sql/upgrade-20261024-ai-tenant.sql` | AI 4 表补 tenant_id（多租户模式下 AI 模块读写修复） |
| `sql/upgrade-20261025-tenant-full.sql` | 全库租户化路径 A：16 表补 tenant_id + 联合唯一键调整 |
| `sql/upgrade-20261025-ai-usage-menu.sql` | AI 用量统计菜单与权限 |
| `sql/upgrade-20261026-ai-route-record.sql` | AI 智能路由审计表 `wf_ai_route_record` |
| `sql/upgrade-20261027-callback.sql` | 业务回调 `wf_business_callback` / `wf_callback_record` + 菜单权限 |
| `sql/upgrade-20261027-flowlong127.sql` | FlowLong 1.2.7 任务/实例表新增 `urgent`（紧急程度）列 |
| `sql/upgrade-20261029-project-example.sql` | 业务示例模块 `demo_biz_project` 表、菜单（id 280-284）与超管授权 |
| `sql/upgrade-20261113-plugin-module.sql` | 插件体系：sys_plugin 四表、sys_menu 归属两列、插件管理菜单（id 2600-2607）、License 到期巡检任务、demo 存量菜单插件化迁移 |
| `sql/upgrade-20261115-plugin-charge-mode.sql` | 插件收费双模式：`sys_plugin` 补 `charge_mode`（1 收费授权 / 0 免费开放）+ 收费模式切换按钮（id 2608） |
| `sql/upgrade-20261029-urgent-dict.sql` | 紧急程度字典 `wf_urgent`（常规/重要不紧急/紧急不重要/紧急且重要） |
| `sql/upgrade-20261030-title-rule.sql` | `wf_process_ext` 补 `title_rule` 列（流程标题规则） |
| `sql/upgrade-20261110-im-notify.sql` | 审批 IM 推送：`wf_im_channel_config` 表、开关种子、按钮权限（v1） |
| `sql/upgrade-20261111-ai-reasoning.sql` | AI 消息表补 `reasoning_content` 列（思考过程存储） |
| `sql/upgrade-20261112-im-unique-tenant-channel.sql` | IM 渠道配置唯一索引调整为「租户 + 渠道」，`deleted` 墓碑列 BIGINT 对齐 |
| `sql/upgrade-20261112-tenant-wf-event-audit.sql` | 工作流事件审计表补 `tenant_id`（多租户开闸配套） |
| `sql/upgrade-20261116-contract.sql` | 合同模板模块：`ct_template`/`ct_template_version`/`ct_contract` 三表 + 菜单权限（285-299）+ 合同分类字典 |
| `sql/upgrade-20261117-contract-category.sql` | 合同分类树形化：`ct_category` 树表 + 字典迁移两级树 + 模板改挂 `category_id`（删旧 `category_code` 列）+ 分类菜单（326-330），原分类字典停用 |
| `sql/upgrade-20261116-contract-orientation.sql` | 合同模板纸张方向：`ct_template` 补 `paper_orientation`（PORTRAIT/LANDSCAPE） |
| `sql/upgrade-20261116-contract-margin.sql` | 合同模板页边距档位：`ct_template` 补 `margin_preset`（窄/正常/宽，Word 同口径） |
| `sql/upgrade-20261117-contract-remark.sql` | 合同备注：`ct_contract` 补 `remark`（任意状态可改的管理性信息，不参与渲染与定稿快照） |
| `sql/upgrade-20261117-attachment-refactor.sql` | 附件体系重构：`sys_attachment` 补 `file_config_id` 列+回填（幂等）、`biz_type` 归一（APP_AVATAR→avatar、brand-logo→brand_logo）、附件孤儿回收任务种子（默认暂停） |
| `sql/upgrade-20261127-position-dept.sql` | 岗位所属部门：`sys_position` 补 `dept_id` 列（老库兜底）+ `idx_dept_id` 索引（幂等） |
| `V2026120701__agent_platform.sql` | Agent 底座：Agent 编码改全局唯一，补工具范围 |
| `V2026120702__agent_config_runtime.sql` | Agent 运行设置纳入全局配置 |
| `V2026120801__ai_usage_tenant_key.sql` | AI 日用量按租户去重 |
| `V2026120802__ai_model_health.sql` | 模型配置补健康状态，区分人工启停与探测 |
| `V2026120803__agent_approved_operations.sql` | 新建 `ai_agent_operation`，待办补候选审批人 |
| `sql/upgrade-20261208-contract-orientation-width.sql` | 合同模板纸张方向列加宽 |
| `sql/upgrade-20261209-agent-long-tasks.sql` | ⚠ 先停旧版写入与调度；Agent 通用后台任务表 `ai_agent_task` |
| `sql/upgrade-20261209-agent-task-in-flight.sql` | ⚠ 先停旧版工作节点；后台任务补在途步骤标记 |
| `V2026120907__agent_task_deadlines.sql`（`forge-module-ai`） | 后台任务补任务与步骤时限 |
| `sql/upgrade-20261209-agent-tool-approval-resume.sql` | ⚠ 先停旧版审批执行者；Agent 工具审批恢复任务表 |
| `sql/upgrade-20261209-agent-execution-profile.sql` | 业务 Agent 运行记录补阶段、预算与失败分类 |
| `sql/upgrade-20261209-agent-run-step-error-column.sql` | 统一历史运行步骤表的 `error` 列 |
| `sql/upgrade-20261209-contract-draft-task.sql` | 旧合同分章起草任务表，已被取代，可跳过 |
| `V2026121001__dept_import_permission.sql` | 部门导入按钮权限 |
| `V2026121002__dept_leader_user.sql` | 部门负责人账号列 `leader_user_id` |
| `V2026121001__contract_review_access.sql`（`forge-module-contract`） | 合同评审按钮权限与风险级别字典 |
| `sql/upgrade-20261216-agent-skills.sql` | Agent 技能绑定 |
| `sql/upgrade-20261216-skill-center.sql` | 平台技能中心 |
| `sql/upgrade-20261216-tenant-skills.sql` | 租户私有技能 |
| `sql/upgrade-20261216-agent-capabilities.sql` | Agent 能力配置（试跑按钮） |
| `sql/upgrade-20261216-agent-knowledge.sql` | Agent 知识库授权与风险字典 |
| `sql/upgrade-20261216-bot-pilot.sql` | BOT 试点：岗位与执行流水 |
| `sql/upgrade-20261216-schedule-execution.sql` | 统一调度：任务执行流水 |
| `sql/upgrade-20261216-permission-diagnosis.sql` | 用户权限诊断按钮 |
| `sql/upgrade-20261217-bot-reports.sql` | BOT 汇报规则与站内投递记录 |
| `sql/upgrade-20261217-ai-memory.sql` | 长期记忆 |
| `sql/upgrade-20261217-ai-experience.sql` | 经验复用 |
| `sql/upgrade-20261217-ai-menu-groups.sql` | AI 管理菜单分组 |
| `sql/upgrade-20261217-ai-memory-reply.sql` | 长期记忆补来源回复 |
| `sql/upgrade-20261217-ai-application.sql` | 应用中心 |
| `sql/upgrade-20261217-ai-task-center.sql` | 任务中心 |
| `sql/upgrade-20261217-ai-task-detail.sql` | ⚠ 部署时暂停写入；任务详情与实时进度 |
| `sql/upgrade-20261217-ai-evaluation.sql` | 评测中心 |
| `sql/upgrade-20261217-ai-evaluation-plus.sql` | 评测增强 |
| `sql/upgrade-20261217-ai-evaluation-scenario-cleanup.sql` | 清理旧的内置评测场景字典 |
| `sql/upgrade-20261217-sys-yes-no.sql` | 字典管理「系统内置」列的是否字典 |
| `sql/upgrade-20261217-contract-category-dict-cleanup.sql` | 清理已停用的合同分类字典 |
| `sql/upgrade-20261217-ai-evaluation-release.sql` | 评测租户试点与正式发布 |
| `sql/upgrade-20261217-ai-cost-budget.sql` | 成本与预算治理 |
| `sql/upgrade-20261217-ai-experience-plus.sql` | 经验复用增强 |
| `sql/upgrade-20261218-ai-personal-assistant.sql` | 个人智能助手 |
| `sql/upgrade-20261218-ai-mcp-tool.sql` | 只读 MCP 回执试点 |
| `sql/upgrade-20261218-ai-mcp-service.sql` | MCP 服务管理增强 |
| `sql/upgrade-20261218-ai-mcp-agent.sql` | 通用 MCP 工具与 Agent 集成 |
| `sql/upgrade-20261218-ai-mcp-timeout.sql` | MCP 服务超时与调用诊断 |
| `sql/upgrade-20261218-ai-tool-approval.sql` | Agent 工具审批策略 |
| `sql/upgrade-20261218-ai-mcp-public-read.sql` | GitHub 公开仓库免审批资格 |
| `sql/upgrade-20261218-ai-mcp-verification-auth.sql` | MCP 仓库认证核验 |
| `sql/upgrade-20261218-ai-mcp-trace.sql` | MCP 调用追踪 |
| `sql/upgrade-20261220-ai-chat-retry.sql` | Agent 运行重试 |
| `sql/upgrade-20261220-ai-agent-creation.sql` | Agent 创建向导 |
| `sql/upgrade-20261220-ai-bot-identity.sql` | BOT 服务身份与调用预算 |
| `sql/upgrade-20261220-ai-bot-github.sql` | ⚠ 先升级数据库再部署全部节点；GitHub 项目巡检 |
| `sql/upgrade-20261221-ai-automation-center.sql` | AI 自动化中心 |
| `sql/upgrade-20261221-ai-team-handoff.sql` | 团队结构化分工 |
| `sql/upgrade-20261222-menu-new-window.sql` | 菜单新窗口打开 |
| `sql/upgrade-20261223-project-approval.sql` | 项目立项补审批编号与完成时间（示例模块） |
| `sql/upgrade-20261223-project-fields.sql` | 项目立项补立项日期等字段（示例模块） |
| `sql/upgrade-20261223-ai-business-entry.sql` | 业务 AI 入口统一开关配置 |
| `sql/upgrade-20261223-ai-model-status.sql` | 模型配置状态标签字典 |
| `sql/upgrade-20261223-sys-config-boolean.sql` | 系统布尔配置统一存为 `true` / `false` |

注意：

- 带 `sql/` 前缀的是根目录 `sql/` 下的升级脚本；不带前缀的位于 `apps/forge-server/**/src/main/resources/db/migration/`，多数在 `forge-server` 模块，其余已在表中标注模块。同一个变更只列一份脚本。
- 同一天内的脚本有先后依赖，请按表格顺序执行；标 ⚠ 的脚本须先停止对应的旧版服务节点。
- 各脚本的前置条件和所需权限见脚本头部注释，各版本的具体改动见 [CHANGELOG](../../CHANGELOG.md) 对应版本的「升级须知」。
