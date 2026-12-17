# AI 模块（forge-module-ai）使用手册

> 适用范围：`apps/forge-server/forge-module-ai`（后端）与 `apps/forge-web/src/views/ai`（前端管理页）。
>
> AI 能力全部在 Java 端实现（基于 Spring AI 2.0.2 + LangGraph4j 1.9，无独立 AI 服务进程），四个 provider（deepseek/qwen/glm/ernie）统一走 OpenAI 兼容协议直连上游；同步和多模态传输使用 OpenAI Java SDK。纯文本流由 `OpenAiCompatStreamClient` 传输，保留 `reasoning_content` 和末帧用量。

新增业务 Agent、后台长任务或对话编排的实现步骤和代码示例见 [Agent 开发指南](../development/agent-development-guide.md)。

分阶段升级范围、权限边界、验收与回退步骤见 [AI 底座升级计划](ai-upgrade-plan.md)。

## 目录

- [1. 模块概述](#1-模块概述)
- [2. 架构设计](#2-架构设计)
- [3. 前端页面](#3-前端页面)
- [4. API 端点](#4-api-端点)
- [5. 配置项](#5-配置项)
- [6. 数据库表结构](#6-数据库表结构)
- [7. 模型配置指南](#7-模型配置指南)
- [8. 安全注意事项](#8-安全注意事项)
- [9. 故障排查](#9-故障排查)
- [10. 测试运行说明](#10-测试运行说明)

---

## 1. 模块概述

| 能力 | 说明 |
|------|------|
| 多模型对话 | 非流式（同步返回）+ SSE 流式两种模式，支持按 modelId / modelName 选择模型 |
| 思考过程流式 | 思考模型（deepseek-reasoner 等）的 reasoning 增量实时透传，聊天/Agent 页边思考边展示，消除思考期反馈空窗 |
| 会话标题自动生成 | 首轮回复完成后按首条消息 AI 生成短标题；占位标题才生成、手动改名后不再覆盖 |
| 文档解析 | 上传 pdf/docx/txt，基于 Apache Tika 提取文本内容 |
| 文档摘要 | 调用 LLM 生成 brief / detailed / bullet 三种风格摘要 |
| 模型配置管理 | `ai_model_config` 表为唯一配置源（端点/密钥/温度/maxTokens），页面可增删改、启停、切换默认模型、探测可用性 |
| 用量统计 | `ai_api_usage` 表按租户、用户、模型和日期汇总请求量及 token |
| Agent 编排 | LangGraph4j 编排图（代码定义 graph_key）：工具决策循环 + 高危工具人工审批中断 + 检查点恢复，支持对话、定时任务和业务调用 |
| 单 Agent 技能 | 可混合绑定内置和平台发布的技能，固定版本并在运行详情显示指纹。默认无绑定 |
| 平台技能中心 | 维护通用工作方法，使用固定样例试跑，经独立审核后发布，支持版本对比、按租户分发、引用查询、停用和紧急撤回 |
| 租户与团队技能 | 租户发布私有版本，独立 Agent 可覆盖平台默认绑定，团队主管和每名专家分别选版 |
| [应用中心](#221-应用中心) | 按租户和权限展示智能体、智能员工和业务应用，支持搜索、收藏及最近使用 |
| 经验复用 | 本人验收成功运行并分享脱敏方法。独立审阅人可驳回或采纳为租户技能草稿 |
| 长期记忆 | 本人确认个人偏好，获授权成员发布租户事实。支持触发词、有效期、纠错、删除、退出和使用记录 |
| BOT 巡检 | 当前租户内本人负责的只读岗位，手动或定时检查流程积压，按日控制次数。支持汇报草稿、积压升级和审批后站内投递 |
| Agent 团队协作 | Supervisor 调度式多 Agent：主管模型按成员职责动态分派子任务，各专家独立 prompt/模型/工具白名单执行并汇报，全程复用审批中断与检查点机制 |

**支持的模型提供商（`ModelProvider` 枚举）：**

| code | 名称 |
|------|------|
| `deepseek` | DeepSeek |
| `qwen` | 通义千问 |
| `glm` | 智谱GLM |
| `ernie` | 文心一言 |

---

## 2. 架构设计

### 2.1 模块结构

```
forge-module-ai-api/                    # Agent 公共契约、实体、DTO 和枚举
├── api/agent/                          # AgentRuntime / AgentRunRequest / AgentRunResult
├── agent/tools/                        # AgentTool / ToolExecutionContext
├── entity/                             # AiModelConfig / AiConversation / AiMessage / AiDocument / AiApiUsage
├── dto/request/                        # ChatRequest / CreateConversationRequest / DocumentQueryRequest 等
├── dto/response/                       # ChatResponse / MessageResponse / ModelListResponse 等
├── dto/skill/                          # 工作稿、对照报告、审核与版本影响清单
└── enums/                              # ModelProvider / MessageRole / DocumentStatus

forge-module-ai-biz/                    # 业务实现
├── agent/skill/                        # 目录、版本快照、隔离试跑和撤回影响核验
├── client/                             # LLM 客户端层
│   ├── LlmClient                       # 门面接口：chat 非流式 + stream 流式
│   ├── SpringAiLlmClient               # 基于 Spring AI 的实现
│   ├── OpenAiChatModelFactory          # 按 ai_model_config 编程式构建并缓存 OpenAiChatModel
│   └── ModelHealthProbe                # 模型可用性探测（max_tokens=1）
├── service/
│   ├── AiModelResolver                 # 模型解析：modelId → modelName/modelCode → 默认模型
│   ├── TikaDocumentParser              # 文档解析（pdf/docx/txt）
│   ├── DocumentSummarizer              # 摘要生成（三种风格 prompt 模板）
│   └── impl/                           # AiChatServiceImpl / AiDocumentServiceImpl / AiModelServiceImpl
├── config/
│   ├── AiModuleConfig                  # @ConfigurationProperties(prefix = "ai")
│   └── AiClientConfig                  # 通用 RestTemplate（模型传输由 OpenAiChatModelFactory 经官方 SDK/OkHttp 承担，超时按 ai.client.*）
├── agent/                              # Agent 编排（LangGraph4j）
│   ├── kernel/                         # 编排内核：AgentGraphDefinition/Registry/Runner/State/Context + MysqlCheckpointSaver
│   ├── graph/                          # 编排图：ConversationalAssistantGraph（单 Agent）/ SupervisorTeamGraph（团队协作）/ DecisionJsonParser
│   ├── tools/                          # 工具：ToolRegistry + SqlQueryTool(高危) / HttpFetchTool / TableSchemaInspector
│   ├── schedule/                       # 两种来源共用的调度器、窗口与状态流转
│   ├── job/                            # 通用任务的 Quartz 入口、执行队列与无登录用户的工作线程
│   ├── bot/                            # 本人岗位、周期、额度、执行与私有草稿
│   └── lifecycle/                      # 运行数据生命周期清理
└── controller/admin/                   # AiChatController / AiModelController / AiDocumentController / AiAgentController / AiAgentTeamController
```

### 2.2 LLM 调用链路

```
Controller → AiModelResolver.resolve(request)   # 解析出 AiModelConfig
           → LlmClient.chat / stream            # 门面调用
           → OpenAiChatModelFactory.get(config) # 获取（或构建）模型实例
           → 上游 OpenAI 兼容端点（/chat/completions）
```

### 2.3 模型选择与业务接入

显式指定模型 ID、名称或编码时，模型必须已启用且匹配所需能力。省略模型时，按管理端默认模型、`ai.models.default-model`、ID 最小的启用兼容模型依次选择。文本生成和图文理解目前走聊天协议。健康探测结果单独展示，管理员控制启停。

业务模块仅依赖 `forge-module-ai-api`。文本生成和结构化决策使用 `AiTextRuntime.generate(AiTextRequest)`，业务 Agent 使用 `AgentRuntime.runOn(definition, resourceId, authorizeAndLoad)`。工作流审批和路由是文本调用示例，回调诊断是带授权工具的示例。

调用方准备已授权发送的数据，提供场景编码、模型、总时限及可选 JSON 对象约束。业务文本接口按明确指定的备用模型顺序尝试，返回实际模型、用量和终态。服务端以请求 ID、租户、来源和模型记录尝试日志，工作流继续校验输出字段并执行自身降级。

### 2.4 模型实例缓存与重建（OpenAiChatModelFactory）

- 实例缓存在 `ConcurrentHashMap<modelConfigId, CachedModel>`，以**配置指纹**（endpoint/apiKey/modelCode/温度/maxTokens 等）标识
- 调用 `get(config)` 时指纹一致直接复用，指纹变化自动重建；配置更新后调用 `evict(modelConfigId)` 主动失效
- 因此**修改 `ai_model_config` 后无需重启应用**，模型实例按需重建

### 2.5 流式对话

`POST /admin-api/ai/chat/message/stream` 在请求线程校验会话并保存用户消息，预留本轮回复。服务端发送消息 ID、思考增量和正文增量。回复与用量保存后发送 `[DONE]`，上游报错或断开时记录失败状态。浏览器收到 `[DONE]` 后重新读取会话，切换会话期间仍按原消息的会话 ID 保存。

同步和流式对话共用会话历史构建逻辑。历史按消息 ID 选取最近的 20 条已完成消息，按上下文预算裁剪后再按正序发送。

### 2.6 Agent 编排架构（LangGraph4j）

**内核（agent/kernel/）：**

| 组件 | 职责 |
|------|------|
| `AgentGraphDefinition` | 图定义接口：graph_key 对应一个实现，`build(ctx)` 构建图结构 |
| `AgentGraphRegistry` | 注册表：graph_key → 图定义（Spring Bean 自动收集） |
| `AgentGraphRunner` | 执行器：`runStream`（单 Agent）/ `runTeamStream`（团队）/ `resume`（审批恢复），SSE 事件推送与 run/step 落库 |
| `MysqlCheckpointSaver` | 检查点持久化（`ai_agent_checkpoint` 表，恢复运行状态的依据） |

**内置图（agent/graph/）：**

- `ConversationalAssistantGraph`（graph_key=`conversational-assistant`，单 Agent）：

```
START → multimodal（图片理解，多模态模型，无图自动跳过）
          ▼
       decision（决策节点）◀────────────┐
          │ 严格 JSON 决策：            │
          ├─ action=tool ──→ approval（高危且未审批）──approved──→ tools ──┘
          │                    │__rejected→ summary      │
          └─ action=final ──→ summary（流式总结）→ END
```

  - **decision（工具决策循环核心）**：以该 Agent 的 `system_prompt` + 可用工具清单 + 数据库真实表结构 + `user_prompt_template({input})` + 图片识别结果 + 已执行工具历史构造提示词，决策模型输出严格 JSON：`{"action":"tool","calls":[{"tool":"sql_query","args":{...}}]}` 或 `{"action":"final","answer":"…"}`；解析失败自动重试一次，仍失败按自然语言兜底 final（空输出判失败）
  - **approval（高危审批中断）**：待执行工具含高危（`sql_query`）且本轮未经审批时抛 `GraphInterruptException` 中断。运行进入 `WAITING_APPROVAL` 并生成人工待办，提交审批时持久化恢复任务。通过后从检查点继续，驳回则跳过待确认调用。
  - **tools（工具并行执行）**：多个工具调用并行跑，结果（成功/失败）追加进工具历史供下一轮决策参考，回到 decision 循环
  - **summary（总结回答）**：决策为 final 时直出答案；达到 `max_steps` 上限时由总结模型基于全部工具记录流式总结（SSE 增量打字机输出）
  - **护栏**：决策循环 ≤ `max_steps`（Agent 配置，默认 8）+ recursionLimit = max_steps×3，防死循环
  - **可配置项**：`system_prompt`（人格/工具使用策略）、`user_prompt_template`、`model_bindings`（decision/multimodal/summary 三节点各自绑模型）、`max_steps`；图的节点与边结构代码写死

- `SupervisorTeamGraph`（graph_key=`team-supervisor`，多 Agent 团队协作）：

```
START → supervisor（主管模型决策：按成员职责分派/给最终答案）
          │ dispatch → expert_decide（专家决策：其 Agent 的提示词+模型+白名单工具）
          │               ├─ 高危工具 → expert_approval（中断，人工待办，approve/reject 恢复）
          │               └─ 工具执行 → 循环决策 → expert_report（汇报回填）
          │ final / 达 max_rounds → summary（流式总结）→ END
```

- 专家为"逻辑子图"：复用单 Agent 的审批中断（专用 `expertApproval` 状态键，驳回不污染后续专家）、检查点恢复、SSE 事件（payload 附 `agentCode/agentName`）
- 护栏三层：团队 `max_rounds`（主管轮次）→ 成员 `max_steps`（专家内循环）→ recursionLimit 按成员步数动态估算

对话和团队可在[当前授权范围](#215-知识与工具)内使用 `sql_query`（需人工确认）、`http_fetch` 和 `document_search`。进入「AI 管理 → 智能体与自动化 → 智能体管理 → 工具目录」可查看工具所属模块、参数、审批要求及关联 Agent。Agent 每行「能力与工具」中的「工具」显示该配置的工具目录和来源，「查看能力」展示具体入口下的生效范围。

在 AI 对话选择「智能对话助手(Agent)」，可以问「我的待办有哪些」或「近 7 天哪些流程积压最多」。两个工具均无需审批。

- **我的待办**汇总本人名下尚未处理的流程和 Agent 待办，每类给出总数和最近 5 条。流程部分沿用 `workflow:task:list` 权限和本人待办的查询规则。Agent 部分仅列出明确将本人设为审批人的待办。无权查询的来源会单独标明。
- **流程积压统计**沿用 `workflow:instance:list` 权限。按当前租户过去 7 天发起且仍未结束的流程实例计数，同一流程编码的不同版本合并，展示积压最多的 10 个流程。

新增工具的参数声明、注册和授权示例见 [业务只读取证工具](../development/agent-development-guide.md#31-增加只读取证工具) 和 [通用对话 Tool](../development/agent-development-guide.md#42-定义通用对话-tool)。

团队成员可继承当前开放的通用工具、禁用全部工具，或只允许所选工具。编排使用同一策略生成模型工具清单、校验执行并处理审批恢复。遇到损坏的存量配置，编辑页会提示重新选择策略。

**触发入口：** 对话 `POST /ai/agent/chat/stream`（`agentCode` 与 `teamCode` 二选一）；定时任务 `ai_agent_job`（`agent_code` 与 `team_code` 二选一）

### 2.7 接入业务 Agent

业务模块依赖 `forge-module-ai-api`，把 Agent 定义注册为 Spring Bean。底座在启动时按稳定编码补齐全局配置，已有模型、提示词、预算和启停设置继续生效。业务代码控制来源、资源类型、工具与预算上限。管理员在「AI 管理 → 智能体与自动化 → 智能体管理」中调整决策模型、提示词、工具轮数、每轮工具数和总时限。

**接入只读 Agent**

1. 实现 `AgentDefinition<I, R>`。在 `spec()` 中声明能力和默认配置，在 `resultType()` 返回结果 DTO 的类型。底座按该类型生成 JSON Schema 并附在模型提示词中。可以用 record 构造器校验文本长度和跨字段约束。
2. 业务入口完成权限检查，再调用 `runtime.runOn(definition, resourceId, authorizeAndLoad)`。底座绑定当前用户、租户、来源和资源。回调负责复核对象权限并加载模型输入。已由业务服务授权的数据也可直接由回调提供。
3. 需要取证时，声明 `TypedReadTool<P, V>`，把 `definition()` 放进 `Spec.tools`，在 `prepare` 中用 `bindOnce` 绑定到本次资源。参数 record `P` 生成目录和模型使用的 Schema，并在执行前按同一类型解析。业务参数范围在 record 构造器校验。空对象使用 `NoArguments`。工具结果分别提供模型投影、进程内证据 `V` 和可审计摘要。
4. 在 `verifyResult` 中声明完成条件。底座先校验输出结构，再把本次已完成的工具证据交给业务验收。调用 `Completion.accept(summary)` 接受通过验收的结论，并可附上允许显示在运行历史的摘要。证据缺失、引用错误或结论与证据不符时，调用 `Completion.reject()`。
5. `AgentOutcome` 包含运行 ID、状态、类型化结论、安全失败说明及工具证据。调用方可以复用已有证据进行规则降级，HTTP 入口可通过 `view()` 返回经过验收的结果及失败说明。

流程诊断的接入类为 `WorkflowDiagnosisAgentAdapter`，位于工作流模块的 `framework.ai` 包。流程实例详情点击「排查异常」。未结束实例使用 `APPROVAL_TIMELINE` 核验待处理节点、等待时长和近期审批动作。时间线不传送人员标识、审批备注和流程变量。已结束实例使用终态投递和回调订阅工具。诊断服务核对结论与实际证据，验收失败时返回规则诊断结果。业务模块提供 Spring Bean 即可注册 Agent 并补齐初始管理配置。

合同模板起草可使用 `contract_reference_clauses` 按主题取最多三条参考片段，附模板及版本。参考来源限定在发起人有权查看的同租户同分类启用模板，使用当前版本。短稿和目录阶段可以调用检索。分章任务在检查点保留原参考版本，后续正文复用片段，断点续跑前复核来源权限。没有可用参考时仍可起草，生成结果继续由用户在编辑器预览并手动保存。

**接入审批写操作**

1. 实现 `ApprovedAgent<I, R, C>`。模型返回建议 `R`，业务模块在 `propose` 中复核资源。需要变更时返回 `Optional.of(proposal)`，提议包含带版本的命令、候选用户 ID 集合和变更明细。待办、命令和运行的待审批状态同事务提交。无需变更时返回 `Optional.empty()`，运行以 `SUCCEEDED` 结束，并记录无需变更的说明。
2. 审批人从右上角用户菜单进入「我的 Agent 待办」。当前租户内任一指定候选人可通过或驳回。通过后命令进入可执行状态，驳回后运行结束。待办详情分别展示审批状态与业务执行状态，失败时还可查看原因。两种决定均使用条件更新防止重复办理。
3. 在 `execute(operationId, command, scope, approverId)` 中复核当前业务权限与资源状态，执行并验证本地写入，再返回可显示在运行历史的安全摘要。后台节点按租户领取命令，每个命令具有稳定的 `operationId`。业务写入、执行完成标记、运行终态和摘要在同一数据源和事务中提交。暂时性失败回滚后退避重试，累计五次失败后终止。领域拒绝或命令版本不匹配直接终止。服务重启后扫描已批准的命令继续执行。
4. 同事务保证适用于本地数据库。接入远程副作用时，业务模块需要提供能按操作 ID 去重的外部接收端及事务消息投递。

合同模块的 `ContractTitleAgent` 是写操作示例。编辑人在草稿行点击「AI 标题建议」，模型收到原标题、业务主题和合同类型。合同模块指定创建人为审批人，并冻结原值、建议值和草稿版本。批准后重新检查草稿版本、当前创建人和发起人的编辑权限。更新后在同一事务内回读合同，确认草稿已经保存建议标题，再记录完成摘要。

```java
var outcome = agentRuntime.runOn(titleAgent, id.toString(), () -> titleAgent.load(id, topic));
```

最小的只读接入示例是 `WorkflowProgressAgent`。注册一个定义，声明进度信息和模型输出类型，复核实例权限及状态后返回结果。管理端在流程实例详情的「实例信息」中展示「AI 进度摘要」。业务入口是 `POST /admin-api/workflow/instance/{id}/progress-summary`，使用现有流程查询权限和工作流管理员规则。 具备 Agent 运行历史权限的用户可从结果直接打开本次记录。

已有库在前序 Agent 迁移之后应用 `V2026120803__agent_approved_operations.sql`。全新数据库使用 `sql/init-ai.sql`。通用对话和团队工具审批沿用原审批权限，使用独立恢复队列。

### 2.8 接入后台长任务

1. 在业务模块注册 `AgentTaskDefinition<I, C, R>`，声明稳定编码、入参、检查点、最终结果和按范围适用的业务权限。业务提交接口校验目标资源，把冻结后的 DTO 和预计工作项数交给 `AgentTaskRuntime.submit`。
2. `SequentialAgentTask.run` 复用顺序遍历、在途标记和逐项保存。自定义编排在开始模型或外部调用前调用 `Context.progress`，完成一项后用 `save` 保存通过验收的结果。底座独立续租，领取过期任务时从最后的安全检查点继续。若最后一步已开始且结果未保存，任务保留进度并提示手动重试。执行线程按发起人的当前账户、角色和权限进入任务租户。
3. 后台队列、并发领取、上下文、失败状态和原任务重试由 `ai_agent_task` 统一处理。前端复用 `AgentTaskList`，从 `/ai/agent/task/list` 读进度，从 `/{id}/result` 查完整结果，用 `POST /{id}/retry` 重新排队。所有操作校验租户、任务归属和业务权限。

`ContractDraftTaskDefinition` 负责按目录继续生成合同章节，结果交给编辑器预览和手动保存。`WorkflowBatchDiagnosisTask` 按实例复用现有诊断 Agent，每成功诊断一条就保留结论和证据。

同分组的等价请求返回原任务，变更要求或目标时返回 409。任务默认限时 900 秒，单步默认限时 120 秒，类型定义可按业务覆盖。超过限时后，调度器保留检查点、使旧租约失效并尝试中断本地线程。调用方应给自己的 I/O 设置超时并响应中断。显式重试从最近的检查点获得新时限。改变检查点格式时，任务定义可通过 `checkpointVersion()` 和 `restoreCheckpoint(...)` 转换旧数据。

已有库运行 `sql/upgrade-20261209-agent-long-tasks.sql` 前，先停旧版服务的任务提交和调度。脚本复制旧合同任务的原编号、目录、章节和预览，已迁入的记录在重复执行时保留进度。旧表仍为运行中的记录保留检查点并提示手动重试。随后执行 `sql/upgrade-20261209-agent-task-in-flight.sql` 和 AI 模块迁移目录下的 `V2026120907__agent_task_deadlines.sql`。全新数据库使用 `sql/init-ai.sql`。

长任务终态默认保留 30 天，可通过 `ai.agent.retention.task-days` 配置。失败任务在保留期内可继续重试，待执行和运行中任务不会被清理。

### 2.9 对话和团队工具审批恢复

- 审批决定、运行恢复状态和 `ai_agent_approval_resume` 在同一事务提交。提交后事件用于唤醒线程池；服务重启、事件丢失或线程池满载时，由定时扫描领取未执行的任务和过期租约。每次新的审批只覆盖当时待确认的工具和专家检查点。
- 首次生成审批待办时，先保存检查点，再同事务提交待办和待审批状态。还没有审批恢复任务的运行使用独立心跳。超过两分钟没有心跳且没有待执行的已审批命令时，由补扫明确标记失败。
- 恢复期间在发出工具调用前记录凭据，返回后保存结果，再推进图检查点。旧租约无法覆盖新执行者的进度。已保存结果的工具在恢复时直接复用；只有发出记录、无法核验结果的工具会使运行明确失败，避免再次发出调用。
- 恢复前重验 Agent 或团队启用状态，以及会话发起人的当前执行权限。权限失效或配置停用时，运行结束并通知发起人。
- 存量库先停止旧版服务，再执行 `sql/upgrade-20261209-agent-tool-approval-resume.sql`。脚本补入已经办理、仍卡在执行中的旧工具审批。旧记录缺少工具凭据，补扫时会提示执行状态无法核验并结束运行。尚待审批的待办在新版本提交后使用恢复队列。

### 2.10 业务 Agent 提示词与预算

- 代码通过 `AgentDefinition.requiredInstructions()` 和 `Input.phase` 声明必须遵守的业务规则和阶段限制。管理员通过「任务指导」设置表达及任务偏好，业务数据通过本次输入传递。
- 每次运行记录代码规则和管理配置的独立 SHA-256 指纹、阶段编码及预算。运行详情可查看这些元数据和失败分类。模型超时为 `MODEL_TIMEOUT`，上游调用失败为 `MODEL_ERROR`，结构和业务验收分别为 `INVALID_FORMAT`、`BUSINESS_REJECTED`。历史记录不持久化本轮业务输入或提示词正文。

| 阶段 | 总时限上限 | 单次输出上限 |
| --- | --- | --- |
| 合同短稿预览 | 40 秒 | 3,500 token |
| 合同目录 | 30 秒 | 1,800 token |
| 合同单章 | 45 秒 | 3,600 token |
| 合同标题建议 | 20 秒 | 700 token |
| 流程终态诊断 | 35 秒 | 1,600 token |
| 流程实例进度摘要 | 15 秒 | 700 token |

实际时限采用阶段、业务定义及管理员配置中较短的值。实际输出上限采用阶段及模型配置中较低的值。存量库执行 `sql/upgrade-20261209-agent-execution-profile.sql`，脚本会将仍为旧默认值 15 秒的流程诊断改为 35 秒。

流程终态诊断使用 JSON 决策协议，工具选择和证据结论都按结构化对象返回。其他业务 Agent 默认沿用运行时的工具协议策略。

对话、团队、定时任务和单次审批恢复共用整轮预算，默认 120 秒，可通过 `forge.ai.agent.run-timeout-seconds` 调整。等待人工期间单独计算，每次恢复重新获得执行预算。

### 2.11 单 Agent 技能

在「智能体管理」中找到使用 `conversational-assistant` 编排图的配置，点击「技能」。编辑者须有 `ai:agent:config` 权限，多租户部署还须为平台管理员。**改绑影响沿用平台默认值的租户**，建议先在隔离环境中验证。

1. 目录同时列出内置技能和可绑定的平台版本。展开「预览方法说明」核对文本，平台正文另需 `ai:skill:query` 权限。点击「添加」，用「上移」「下移」调整顺序。最多 3 项，同一编码只允许一个版本。
2. 点击「保存绑定」。列表显示已绑定数量。如果其他管理员先保存了不同的顺序或版本，本次提交会被拒绝。使用「放弃修改并刷新」获取最新状态，再重新编辑。
3. 发起新的对话、单 Agent 定时任务或业务调用。在「运行历史」打开详情，按顺序查看版本和 SHA-256 指纹，悬停可看完整指纹。无模型调用的快捷回复仅记录配置，技能不会改变固定回复。
4. 清空所有条目再保存，可恢复后续运行的默认行为。已进入工具审批的运行使用原快照，原来未绑定的仍不绑定。原版本缺失或指纹变化时，恢复会在工具执行前终止。

| 固定版本 | 方法 | 示例 |
| --- | --- | --- |
| `evidence-check@1` | 证据核对 | 对比不同日期的流程积压时核对统计范围，区分查询失败和零积压 |
| `action-list@1` | 行动清单 | 将异常整理为下一步和完成条件，标明哪些仍需审批 |
| `incident-analysis@1` | 异常归因 | 按流程实例还原异常时间线，给出区分可能原因的核验方法 |

技能只提供方法说明，不执行脚本、不替换变量、不新增工具或授予数据权限。单 Agent 的原始配置、Java 业务规则、结果 Schema 和审批路径保留。团队主管与成员不继承单 Agent 的技能。通用 AI 对话未选 Agent 时也不应用技能。

**维护内置版本**　正文位于 AI 业务模块的 [技能资源目录](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/resources/ai/skills)，按 `编码/版本号/SKILL.md` 存放。每份正文使用 UTF-8，去除首尾空白后为 1 至 800 个 Java 字符。通过 [AgentSkillCatalog](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/skill/AgentSkillCatalog.java) 声明编码、版本、名称和说明。新增版本时保留原目录和注册项，在 `AgentSkillCatalogTest` 中追加名称和正文的指纹。完整部署后再显式改绑。

---

### 2.12 平台技能中心

从「AI 管理 → 知识与技能 → 平台技能」进入。多租户部署仅平台管理员可访问，所有操作均须有查询权限，其他权限见 [接口清单](#46-平台技能中心)。至少准备两个不同的账号，分别负责编辑送审与审核。平台内容可随全局 Agent 在多个租户中使用，禁止录入凭据、个人信息或真实业务材料。

**用 AI 起草**　技能中心和租户技能页都提供「AI 创建技能」。需要当前入口的查询、编辑和试跑权限。多租户部署须先切换到具体租户，运行记录归属当前租户，技能的保存范围仍由入口决定。后端启动时自动注册「技能创建助手」`skill-creator`，可在 Agent 管理中选择文本模型或沿用默认模型。

输入最多 1000 个字符的脱敏需求，例如「每周对比流程待办量，列出异常和核实步骤，标记缺失数据」。点击「生成草稿」后，核对并修改编码、名称、适用场景和方法说明。可选择「调整需求」重新生成，成功时会替换当前编辑内容。生成只产生 Agent 运行记录，点击「保存草稿」才会创建技能。仍须完成以下试跑、送审和发布步骤。

1. **新建工作稿**。选择「新建技能」。编码以小写字母开头，由 2 至 48 个小写字母、数字或连字符组成，保存后不可更改，内置编码保留。名称最多 80 字符，适用场景最多 240 字符，方法说明最多 800 字符。仅支持纯文本和列表，禁止模板、HTML、链接和图片。保存冲突时保留本地编辑内容，请先核对最新修订。
2. **对照试跑**。启用默认文本模型后，确认工作稿可发送至模型服务。系统用同一个模型处理流程积压、回调超时两份虚构输入，分别使用最近可绑定版本和当前稿。没有可绑定版本时，基准不含技能。完整试跑调用 4 次，计入用量。每次最多等待 12 秒，输出上限为 512 token 或更低的模型配置。试跑不加载会话、业务数据或工具。
3. **送审**。在「对照试跑」核对两组输出、结构通过数、耗时和 token 差额。结构检查要求输出为仅含 `summary` 和 `next` 两个非空字符串的 JSON 对象。候选稿两个样例均通过后才可送审。核对答案时还要检查是否虚构事实、混淆净变化与办结量或在证据不足时下结论。试跑期间工作稿或基准变化，须重新试跑。
4. **审核与发布**。送审锁定当前修订和内容指纹，作者及送审人不得自审。审核员填写人工结论，选择通过或退回。保存修改后需要重新试跑和审核。通过后由发布人点击「发布新版」，生成如 `process-check@1` 的固定版本。发布只增加可选版本，现有 Agent 继续使用原绑定。按 [单 Agent 技能](#211-单-agent-技能) 显式选用新版。
5. **比较与回滚**。打开「版本与引用」，可选择任意两个版本或工作稿，对比名称、场景和逐行正文。需要回滚时，从当前版本的「引用与影响 → 调整绑定」移除当前版，改绑仍可用的旧版并保存。也可将历史内容复制到工作稿，重新走试跑、审核、发布流程。

| 操作 | 后续运行 | 已启动的运行 |
| --- | --- | --- |
| 改绑或解绑 | 按新顺序执行 | 审批恢复仍用原快照 |
| 停用版本 | 禁止新绑定和带此版本的新运行，已有绑定需调整 | 原审批可按快照恢复 |
| 紧急撤回 | 同样阻止新绑定和新运行 | 按快照取消相关运行，驳回待办和等待执行的命令，清理审批恢复队列。不能撤销已发生的外部操作，也不能保证中断已发出的请求 |

停用和撤回前须核对所有引用的 Agent 以及各租户在途运行的编号和状态，填写原因并再次确认。范围变化时需重新确认。停用或撤回后没有原地恢复入口。技能中心保留历史版本，操作记录展示最近 100 条。试跑报告仅记录固定样例、限长输出（每条最多 1200 字符）、用量和结果，历史操作列表只展示摘要。审核指纹覆盖编码、名称、场景与正文，运行快照中的指纹仅覆盖注入模型的名称与正文，两者用途不同。

---

### 2.13 租户与团队技能

多租户部署先切换到具体租户。当前租户由服务端上下文确定。单租户部署沿用默认租户 1。选用技能不会增加工具、数据或审批权限。

| 入口 | 操作与生效范围 |
| --- | --- |
| 技能中心 → 版本与引用 → 租户授权 | 平台管理员选择租户或填写编号，确认授权单个可用版本。租户获得预览和绑定权限。后续新版需要单独授权 |
| AI 管理 → 知识与技能 → 租户技能 | 参照[平台技能发布流程](#212-平台技能中心)完成私有工作稿、试跑、独立审核和发布。工作稿、历史版本、影响清单、审核记录均限制在当前租户 |
| Agent 管理 → 租户技能 | 默认沿用平台绑定。关闭「沿用平台默认」后，用本租户选择的有序列表整体替换。保存空列表表示该租户禁用技能。重新打开开关并保存可恢复继承 |
| Agent 团队 → 角色技能 | 主管和每名专家独立选版，初始均为空。主管的技能参与调度和汇总。专家只加载各自的方法。移出成员会清除其绑定，再加入时须重新选择 |
| 运行历史 → 详情 | 查看单 Agent 或各团队角色实际采用的版本引用与内容指纹。旧运行不追补新技能 |

每个目标最多选择 3 项，同一来源、同一编码只能选择一个版本。租户绑定使用带来源的引用，例如 `builtin:action-list@1`、`platform:process-check@1`、`tenant:process-check@1`。来源相同、编码相同的私有版本仍按租户隔离。全局默认绑定继续使用原有的 `编码@版本`。

**撤销授权**　撤销后保留显式绑定，阻止依赖该授权的新运行和审批恢复。请移除失效引用或改选可用版本。重新授权同一可用版本后原绑定可以继续使用。全局 Agent 默认使用的平台方法独立于租户分发权限。如需让所有入口停止使用某个版本，在技能中心核对影响后停用或紧急撤回。平台影响页只汇总租户绑定数量，私有版本可定位本租户的具体角色。

**审批恢复**　团队任一角色绑定技能后，运行记录固定租户、团队、主管及所有成员的 Agent 编号、版本和指纹。改绑仅影响新运行。恢复时核对成员集合、版本、指纹和当前授权，任一项不符即在工具执行前停止。审批通过的业务命令在后台实际写入前也会按原快照复核，在写事务中锁定版本和授权。此时若已撤权，命令和运行标为失败，不执行业务写入。普通停用允许已开始的运行按原快照恢复。紧急撤回按快照取消相关运行，无法撤销已发出的外部请求。

---

### 2.14 Agent 能力配置

进入「AI 管理 → 智能体与自动化 → 智能体管理」，点击「查看能力」。手机上先点选一行，在底部选择操作。入口适用于使用 `conversational-assistant` 图的独立 Agent。主管和专家仍通过[团队角色技能](#213-租户与团队技能)分别配置。

**核对生效范围**

| 核对项 | 如何判断 |
| --- | --- |
| 调用来源 | 通用 Agent 可切换「用户对话」和「定时任务」。定时入口按无登录用户的工具范围预览，不创建任务。业务 Agent 显示服务端声明的来源、资源类型和审批要求 |
| 预算 | 查看步数、每轮工具数和总时限。业务定义给出代码上限，管理员只能收窄。业务阶段另列生效时限、输出上限和决策协议。通用图未设置独立的每轮工具数限制时显示「—」 |
| 模型 | 查看各节点实际选中的模型、类型、编号、输出限制和选择依据。缺少总结模型时可继承决策模型。内置助手优先快速决策时，总结仍保留原始设置。决策模型不可用时无法试跑 |
| 工具 | 对话按当前用户、租户白名单、部署开关和入口筛选，列出工具风险和当前可检索的文档数量。业务工具只列候选范围，具体资源、调用时实际授权的子集和工具返回均不在预览中 |
| 技能 | 按注入顺序显示版本引用及指纹，标明平台默认或租户独立配置。看不到受限版本详情或技能已失效时禁止试跑。平台管理员尚未选择租户时仅能核对全局默认值和编辑配置 |

**比较并保存**　平台管理员或单租户部署的配置编辑者点击「编辑」，调整任务指导、模型或预算后点击「预览变更」。「当前」显示数据库中的值，「拟保存」显示本次草稿的值。提示词和模板只展示长度与摘要。切到「生效能力」核对草稿最终效果，点击「返回编辑」可继续调整。只有点击「确认保存」才修改全局配置。基准变更时必须刷新后重新核对。已运行和待审批的技能快照继续按原规则处理。

**只读试跑**　切到「只读试跑」，若存在业务阶段先选择其一。输入脱敏文本或填入虚构样例，检查模型和预算，点击「开始试跑」并确认。每次调用一次决策模型，使用当前生效技能、任务指导、用户模板以及业务静态规则和结果 Schema。最长 12 秒、最多输出 512 token，受模型和阶段更小限制约束。页面仅展示前 2,400 个字符、耗时和模型返回的用量。

- 输入和提示内容会发往配置的模型服务，可能产生费用。禁止填写真实合同、个人信息、凭据或内部业务材料。预览和比较本身不调用模型。
- 试跑不装载业务对象，不执行工具、审批写入、通知或任务调度，不会创建运行历史、会话和用量记录。工具请求即使出现在回答中，也只按文本展示。刷新或关闭后结果清空。
- 试跑用于核对模型回答与指导是否相符。动态业务事实、资源授权、工具证据和业务结果校验须在实际业务入口另行验收。授权、模型或配置发生变化时请先刷新预览。

---

### 2.15 知识与工具

进入「AI 管理 → 智能体与自动化 → 智能体管理」，多租户环境先选定租户。手机上先点选一行。两个入口都要求 `ai:agent:query`，操作对象取自当前登录身份。租户工具和个人文档分别保存，版本冲突时重新打开核对。

| 入口 | 另需权限 | 生效范围 |
| --- | --- | --- |
| 白名单 | `ai:agent:tools` | 当前租户和该 Agent。独立运行、定时任务、团队中同一专家及业务调用均受限制 |
| 知识库 | `ai:agent:knowledge` 和 `ai:document:query` | 本人在当前租户为该对话 Agent 选择的文档。独立对话与同一 Agent 担任专家时共用 |
| 运行历史 → 步骤明细 → 文档定位 | 知识库权限及 `ai:agent:run` | 仅原发起人可打开仍有权访问且原文未变的命中片段 |

**工具白名单**　未保存过白名单时沿用原有入口范围。首次保存会固定勾选的编码，以后新增的编码需要单独开放。「全部关闭」后保存空列表会禁用该 Agent 在本租户的所有工具。需要恢复可重新勾选。业务调用仍由所属模块提供已授权的资源和工具，白名单只能缩小范围。团队再与专家的角色策略取交集，旧的空数组仍表示角色继承。新调用及审批恢复会重读权限，已发出的请求无法收回。

风险由服务端工具定义确定。`READ` 为常规只读。`RESTRICTED` 包括文档检索、外部网页读取和按资源授权的业务读取。`HIGH` 包括需审批的 SQL 查询和写入操作。网页读取继续受部署域名限制，写入仍走业务审批命令。步骤显示工具名、风险、耗时和状态，失败时可按 `ACCESS_DENIED` 或 `TOOL_FAILED` 核对授权或执行问题。未授权编码可能不显示风险。

**个人知识库**　在「文档管理」上传并等待解析完成。点击 Agent 行的「知识库」，按文件名搜索本人文档，最多选择 50 篇。结果只展示名称和编号，每次显示最近的 30 篇，必要时缩小搜索范围。保存后到「查看能力 → 用户对话」核对可用文档数。文档检索默认无绑定，升级后既有文档也要主动选入。管理员不能替其他人打开私人文档。停用文档工具时绑定仍保留。「全部移除」并保存会撤销本人对该 Agent 的绑定。

- 正式运行按关键词检索文件名、摘要、正文，单次最多十处命中，命中片段会发送到配置的模型。只选择允许发往该模型的材料。定时任务、业务 Agent 和只读试跑均不读取私人文档。
- 如 `[D18:content:41-44]` 表示第 18 号文档解析正文的第 41 至 44 个 UTF-16 位置，首尾均计入。`fileName` 与 `summary` 分别指文件名和摘要。定位依据解析文本，不能对应 PDF 页码。来源表示实际检索命中，仍须核对回答与原文是否相符。
- 只有文档检索且无有效命中时，系统明确提示缺失。工具结果和审批凭据只保存坐标及来源字段指纹。模型收到片段前、团队主管复用汇报前、用户打开引用时都会重新校验。解绑、删除、原文变更或权限撤销后，旧定位不可再取出原文。检索过文档的运行不自动加入下一轮对话记忆。已经发送的内容和已生成的历史回答仍保留，撤权不会改写历史。

### 2.16 BOT 试点

在「AI 管理 → 智能体与自动化 → BOT 巡检」新建「流程积压巡检」。创建人同时是负责人和执行人。新建后保持暂停，建议先试跑，再启用周期。编辑前需暂停并结束尚在执行的手动巡检。多租户部署须切换到具体租户，同租户的其他人也看不到本人的岗位和记录。

**统计口径**　工作流模块注册业务 Agent `workflow-backlog-inspection` 和只读工具 `bot_workflow_backlog`，复用流程积压查询。统计当前租户近 7 天发起且查询时未结束的流程，按流程编码合并版本，取件数最多的前 10 项。结果不包含更早发起的流程，也不能用前十项推算全部积压量。

**草稿与证据**　模型只接收排名中的件数数组，核对首项并选择跟进建议。Java 校验本次工具证据、首位件数、并列或空结果，使用查询返回的流程名和件数生成纯文本。缺少证据或结论不符时标记失败。该岗位不读取个人文档，不修改流程。点击「记录与草稿」可按需查看正文和关联的 Agent 运行。默认只生成草稿，向他人投递须另行[提交汇报审批](#218-bot-汇报)。

**权限**　提交、后台执行、调用工具、继续请求模型和发布草稿时使用负责人当前权限。须有 `ai:bot:query`、`ai:bot:run`、`ai:agent:run`、`workflow:instance:list`，周期执行还需要 `ai:bot:toggle`。岗位 Agent 必须启用，租户工具策略须允许岗位工具。执行时身份或授权失效会停止该次巡检并暂停相应调度，恢复后由负责人重新启用。重新打开历史草稿也会校验当前权限。

**周期与静默**　使用上海时间，启用后从下一个指定时刻开始，每隔 1 至 24 小时执行。静默时段含起点、不含终点，可跨午夜，只影响自动巡检。调度中断恢复时仅处理最近一个到期窗口。静默、岗位忙或额度不足时留下跳过原因。暂停同时取消尚未完成的周期巡检，手动试跑和显式重试仍可使用。

**额度与去重**　每日每个岗位限 1 至 100 次，表单默认 3 次。手动、周期及重试共用，上海时间零点重置。排队时预留 1 次，关联 Agent 运行后计为已用。此前取消或失败释放预留，此后失败或取消仍计一次。一次运行可能包含多轮模型请求，实际费用以模型用量为准。取消无法收回已发出的请求，后续调用和迟到的草稿会被拦截。

同一岗位同一分钟只登记一次首轮尝试，最多一条记录排队或执行。每次领取前持有岗位行锁，释放事务后调用 Agent。排队和领取后各有两分钟截止时间，Agent 自身的执行上限为 30 秒。超时后不自动重放。确认失败原因后，可对窗口的最后一条失败记录重试，沿用窗口并递增序号，按当前配置、权限和数据重新执行。重复点击返回同一尝试编号。

### 2.17 统一调度与执行管理

| 选择入口 | 执行内容 | 身份与可见范围 | 计时和限制 |
| --- | --- | --- | --- |
| Agent 任务 | 给通用 Agent 或团队一条固定指令，支持 `{date}`、`{yesterday}`、`{datetime}` | 所在租户的无登录用户运行，`userId=0`。手动执行也无法读取个人文档。同租户有查询权限的用户可看记录 | 原 Quartz Cron 和时区不变。按计划触发秒去重 |
| BOT 巡检 | 按只读岗位模板核对流程积压，生成汇报草稿 | 以当前租户的负责人执行。本人可管理，草稿单独鉴权 | 上海时间，按分钟去重，保留静默时段与每日额度 |

**操作**　在「智能体与自动化 → 定时任务」新增或编辑时选择一个已启用的通用 Agent，也可凭 `ai:team:query` 在下拉列表选择已启用的团队。菜单可见需要 `ai:agent:job:list`，任务查询需要 `ai:agent:query`。点击「执行」并确认后会打开记录抽屉，也可点击任务名或「记录」查看。抽屉打开时，排队与执行中的记录每 3 秒刷新，仅等待审批时每 10 秒刷新。拥有运行详情权限的用户可点运行编号查看步骤和结果。BOT 从「记录与草稿」打开同一组件。公共列表只含执行摘要，岗位额度和草稿仍由 BOT 接口管理。

**查看运行详情**　从「执行记录」点击运行编号，或从「最近运行」点击「结果」，可直接查看最终回答和步骤。查看任务明细需要 `ai:agent:query`。手动执行和重试的发起人可以查看自己发起的那一次运行。租户管理员和已选中该租户的平台管理员还可以查看该租户的其他任务运行，包括周期执行。其余有查询权限的用户只能查看摘要。

任务以系统身份执行。后端根据当前租户、任务、执行记录和关联运行核对权限，在执行记录和任务列表分别返回 `runReadable` 和 `lastRunReadable`。详情和步骤接口各自重新校验权限。当前租户的管理身份包括类型 2 的平台管理员、类型 1 的历史管理员和类型 0 且持有有效 `TENANT_ADMIN` 角色的用户。撤销角色后再次查询明细会重新核验。管理身份不会自动开放他人的对话、文档、附件、个人运行或 BOT 内容。历史类型 1 保留原有个人资源豁免，个人知识库仍按本人授权。

**触发和去重**　保留 `sys_job` 中的 `agentJobTask.execute`。Quartz 传入系统任务编号和计划时刻，校验关联后按任务所属租户登记。系统任务日志、统计和通知反映回调是否完成，Agent 的成败查执行记录。手动和周期共用首轮窗口，异步重复提交返回已有执行编号。通用任务的旧同步接口仍直接领取并返回运行对象，同秒重复请求或有其他尝试在途时返回业务冲突码 409。

**排队和领取**　`ScheduleDispatcher` 交替分发两种 `ScheduleSource`。每个来源按租户、任务或岗位、窗口和尝试序号保证唯一，两个来源允许同号。`ScheduleLifecycle` 统一管理领取和终态。先锁任务或岗位，领取提交后释放事务，再运行模型与工具。每个实例最多一条排队或执行中的记录。工作池满时留待下轮，忙时其他周期窗口记为跳过。通用任务启动前核对租户，手动和重试还要重新核对触发人的执行权限，执行前清空登录身份。

**停止和取消**　停止通用任务会取消排队中的周期执行，仍可手动执行。已启动的任务须在记录中单独取消。排队或运行期间禁止修改配置、删除任务。取消后拦截后续调用及迟到结果，已发出的模型请求、产生的费用和已执行的外部操作无法撤回。岗位暂停规则见[上一节](#216-bot-试点)。

**超时和重试**　通用任务排队和领取后启动各限 2 分钟，关联运行后按执行时限加 60 秒作为调度收尾期限。启动时写入最近运行编号。过期时核对运行状态，不自动重放。先检查已执行的步骤，再对最后一次失败尝试点「重试」。重试沿用原窗口，序号加一，按当前配置重新执行。移交人工审批后由原待办负责恢复，调度入口不再允许取消或重试。

**审批后的进度**　「执行记录」分别显示最近一轮人工审批结论和原运行的实时状态。办理后沿用同一个运行编号，可继续执行、再次等待审批或结束。等待和恢复中不显示结束时间。驳回后 Agent 可能正常结束并生成说明，被驳回的操作不会执行。

数据库的调度流水保留 `WAITING_APPROVAL` 和移交时刻作为审计依据。记录接口以 `approvalHandoff` 标识已移交，`approvalStatus` 返回最近一轮待办状态，`state` 和 `finishTime` 来自同租户的关联运行。历史记录无需回填。原运行已清理时只提示无法核对，不推断成败。

### 2.18 BOT 汇报

首批支持「流程积压巡检」。收件箱位于「AI 管理 → 智能体与自动化 → BOT 巡检 → 汇报记录」，仅在当前租户内投递。不会发送邮件、即时消息或外部通知。原巡检保持成功，提审、审批和阅读均不再请求模型，也不占巡检额度。

**提交与办理**

1. **手动提审**　负责人从「记录与草稿」打开成功巡检的草稿，点击「提交汇报审批」，选择一名审批人和一名接收人。试跑与失败后重试产生的成功草稿均可手动提交。
2. **周期提审**　暂停岗位并等在途巡检结束，点击「汇报规则」，开启周期提审，选择审批人和常规接收人。可同时设置升级阈值和另一名升级接收人。保存后重新启用岗位，仅新完成的成功周期巡检自动提审。试跑、重试和历史记录不触发。
3. **升级条件**　使用本次工具统计中排名第一的流程积压件数，阈值可设为 1 至 1,000,000 件。若阈值为 10，首项为 9 件则选常规接收人，达到 10 件时仅选升级接收人。空排名按 0 件计算。已设阈值但缺少可信指标时终止提审。两种接收人均须经过审批。
4. **审批**　指定成员从「我的待办」或用户菜单「我的 Agent 待办」核对申请人、接收人、来源和正文后办理。审批只针对当前草稿与目标，不能改写内容。驳回不投递。通过后命令异步执行，审批结果和投递结果分别显示。
5. **查看**　负责人在「汇报记录 → 我的提审」查看进度，按巡检和审批运行编号排查。接收人从「收到的汇报 → 查看汇报」打开已投递的正文。收件人无法通过收件箱查看待审批内容或进入负责人的私有草稿。

**权限与可见范围**

各方均需 `ai:bot:query`，阅读流程积压内容须有 `workflow:instance:list`。审批人与接收人须为本租户启用的成员，且在负责人可见范围内。负责人不能自审，审批人与任一接收人不能相同。常规与升级接收人须不同。

| 身份 | 所需操作权限 |
| --- | --- |
| 负责人 | `ai:bot:report` 可查本人提审记录。提交需具备 [2.16 的执行权限](#216-bot-试点)，含 `ai:bot:run` 和 `ai:agent:run` |
| 配置周期的负责人 | 另需 `ai:bot:edit`、`ai:bot:toggle`。开启规则时检查执行权限、业务授权和全部人选。关闭时清空规则人选 |
| 指定审批人 | `ai:bot:approve`。通用审批权不能替代。待审期间可预览，来源失效仍可驳回 |
| 指定接收人 | `ai:bot:receive`。收件列表和正文均按本人当前权限校验。审批和收件均无需模型执行权 |

**投递与恢复**

- 巡检尝试是事件来源，同租户、同一尝试、同一接收人只能登记一次。重复提交复用原编号，不能换审批人绕过驳回。不同接收人须分别审批。审批命令冻结来源、接收人、审批人和草稿指纹，正文只保留在原巡检中。
- 周期事件与成功草稿同事务登记。统一调度器恢复尚未提审的事件，另建审批运行和待办。命令队列在批准后复核当前身份、岗位、工具授权和草稿指纹，站内凭据与命令完成、运行成功同时提交。中断回滚后按原命令恢复。已送达的凭据不能再次投递。
- 暂停会使尚未投递的周期汇报失效，重新启用也不会恢复旧事件。已发出的待办仍由指定审批人驳回。手动提审不受周期启停影响。已驳回、未能提审或最终投递失败的记录不自动重放。核实原因后如需重新汇报，请重新巡检并审批。

### 2.19 长期记忆

在「AI 管理 → 智能对话」打开「长期记忆」。**召回默认关闭**，按账号与当前租户分别设置。保存偏好不会开启召回。即使召回关闭，也可以在「长期记忆 → 个人偏好」查看、修正或删除已保存的偏好。

1. **添加个人偏好**　在「智能对话」中，找到本人普通对话、Agent 或团队的成功回答，在回答下方点击「添加个人偏好」，AI 会根据这一轮问答填写偏好内容和触发词。例如，询问网站用途时，可能得到「介绍网站时，先概括用途，再说明判断依据」，触发词为「网站」。两项都可修改，通用偏好可留空触发词。没有合适建议或提取失败时，可以重新提取或手动填写。也可直接在「长期记忆 → 个人偏好 → 添加偏好」手动新增。
2. **发布租户事实**　有发布权的成员选择「租户事实 → 发布事实」，填写触发词和适合共享的事实。例如触发词为「青松」，内容为「青松项目例会在每周三下午」。有长期记忆权限的本租户成员均可查看。发布者可以维护本租户的共享条目，不能直接发布个人偏好或关联私人运行。
3. **核对并确认**　每条内容最多 200 字，触发词最多 40 字，有效期 1 至 365 天。每次确认或修正从本次保存起重新计时，表单默认 30 天。修改输入后须重新确认。请勿填写口令、密钥或未经授权的业务资料。
4. **开启或退出**　确认开启「在对话中使用记忆」后，匹配内容会发送到对话所用的模型。随时关闭可停止后续召回。关闭不删除条目，重新开启不会让旧审批获得新的同意。
5. **查看使用记录**　本人可以查看确认、修正、删除、开关变更和对话采用的条目编号、版本、运行或回复编号。采用记录表示该轮选入了参考资料，不代表模型采信或引用了每一条。记录不留存正文或问题。
6. **撤回与过期**　过期后条目保留在管理页，停止召回。删除会清空正文、触发词与条目来源，保留不含原文的历史。已提交给模型的请求和已保存的历史回答无法收回。删除原会话不会自动删除单独确认的偏好。

**提取范围**

点击回答下方的「添加个人偏好」或「重新提取」会调用默认文本模型一次，即使召回关闭也会执行。系统只取本轮问题的前 400 字和回答的前 2,000 字，屏蔽常见链接、邮箱、长号码和部分凭证格式。不会另行读取其他轮次、思考过程、图片、工具步骤或个人文档。手动新增和修正已有条目不会调用模型。

生成时可直接输入，后续返回的建议不会覆盖手动填写的内容。取消弹窗不会保存偏好。确认保存时会重新检查本人的权限、租户和来源。

- 普通对话需 `ai:memory:use`、`ai:chat:query` 和 `ai:chat:create`。新回复保存成功后显示入口，打开历史会话也可提取。生成中、中断、无正文或缺少父问题编号的旧回复不显示入口，可在「长期记忆」中手动添加。保存后显示「来源回复」及回复编号。
- Agent 和团队对话需 `ai:memory:use` 与 `ai:agent:run`。保存后显示「来源运行」及运行编号。

**召回规则**

- 普通对话、单 Agent 和团队主管按问题前 400 字匹配触发词，按字面匹配，不区分英文大小写。命中的专用偏好优先于通用偏好，同类按更新时间倒序。个人与租户各取最多 3 条，超出输入预算时舍弃末尾整条。团队专家不单独加载记忆。业务调用、试跑、定时任务和 BOT 巡检不接入。
- 记忆以用户消息中的 JSON 参考数据传给模型，不能授予工具和数据权限。新运行只登记当次选中的编号和版本。请求模型前按发起人实时权限、同意版本、条目版本、过期和删除状态重查。审批恢复和格式重试不自动改用新条目。使用过记忆的历史回答不自动进入下一轮短期上下文。
- 记忆管理和召回需要 `ai:memory:use`。发布、修正、删除租户事实另需 `ai:memory:publish`。普通对话和 Agent 仍分别要求 `ai:chat:create`、`ai:agent:run`。管理身份不豁免个人归属。长期记忆相关表不能加入通用 AI SQL 白名单。

### 2.20 经验复用

从一次有效的 Agent 或团队对话中保留工作方法，供当前租户评估是否值得做成技能。例如一次流程积压核对用到了统计工具和文档查证，最后用表格汇总。候选会建议统一统计窗口、逐条核对出处、按相同维度列表比较。实际的积压数量、人员姓名和文档内容不进入候选。

**提交人**

1. 在「智能对话」的成功回答下点击「提炼经验」，也可以打开「运行历史 → 步骤明细」。仅支持本人在当前租户发起、有最终回答和成功模型步骤的交互运行。普通模型对话、人工审批中断、后台业务调用、定时任务和 BOT 均不可提交。
2. 阅读仅本人可见的预览。核对结果并勾选验收和分享确认后，点击「验收并提交」。预览不写库，不开启长期记忆，也不依赖记忆开关。
3. 在原入口查看处理结果。待审时可以撤回，驳回后可以查看原因，采纳后可见技能编码和初始工作稿指纹。每次运行只允许提交一份，重复提交返回原结果，撤回或驳回后不能重开。删除原会话会阻止待审候选转稿，已分享的方法记录和已创建的技能保留。

**审阅人**

1. 打开「AI 管理 → 知识与技能 → 租户技能」。「经验候选」入口显示当前租户的候选总数和待审阅数，有待审阅项时显示红色角标。点击后默认查看待审阅列表，可点「全部」或各状态查看对应候选。待审阅数包含本人提交的候选，「你可审阅」只统计其他人提交的待审候选。来源编号用于追溯，审阅权限不提供原始运行、私人记忆和工具详情。
2. 点击「审阅方法」，确认方法是否通用、依据是否充分、是否和已有技能重复。驳回时选择原因。采纳时填写未使用的技能编码，编码冲突可以修改后重试。采纳成功后打开新工作稿。工作稿首条编辑记录包含候选编号，候选中的初始指纹不随后续修订改变。
3. 在技能详情修订方法，执行对照试跑。通过结构检查后送审，由工作稿作者和送审人以外的成员审核，再由有权成员发布。在 Agent 或团队中[按角色显式绑定](#213-租户与团队技能)已发布版本后才会生效。

**权限和提取边界**

| 操作 | 所需权限 |
| --- | --- |
| 本人预览、验收提交、撤回 | `ai:agent:query` 和 `ai:experience:submit` |
| 查看本租户候选及统计、驳回他人候选 | `ai:tenant-skill:query` 和 `ai:experience:review` |
| 采纳为新草稿 | 同时具备上述审阅权限和 `ai:tenant-skill:edit` |
| 试跑、送审、审核、发布及绑定 | 沿用租户技能对应权限，经验审阅不授予这些权限 |

系统在本地识别成功步骤类型、已知工具编码和回答的表格、列表或标题结构，用固定的通用步骤生成方法。重复工具按第一次成功的顺序合并，失败步骤只提示有核验缺口，未知工具名称不输出。不会将对话、模型推理、工具参数、执行结果或记忆正文发给起草模型，也不会把它们放进候选。提取过程不调用模型，无法自动总结业务语义，适用条件和方法质量需人工核对。

### 2.21 应用中心

在「AI 管理 → 应用中心」按名称或用途搜索，按分类筛选。点击卡片右上角的星标可加入或移出「我的常用」，收藏按加入顺序排列。成功打开的应用会进入「最近使用」，最多显示六个不同的应用。两份列表按账号和操作租户独立保存，不影响首页菜单收藏。

所有入口需要 `ai:application:query`，多租户部署下先选择具体租户。打开卡片不会调用模型、创建会话、发起审批或提交任务。

| 应用 | 进入后的操作 | 额外条件 |
| --- | --- | --- |
| 单 Agent、智能体团队 | 打开智能对话并选中目标，首次发送时才创建会话。若已有未发送的内容，请先处理再切换 | `ai:chat:list`、`ai:chat:query`、`ai:chat:create`、`ai:agent:run`。单 Agent 另需 `ai:agent:query`，团队另需 `ai:team:query`。目标须启用且团队成员可用 |
| 我的巡检岗位 | 打开本人岗位列表，查看记录或配置周期 | `ai:bot:query`。执行和汇报按[岗位权限](#216-bot-试点)校验 |
| 流程积压巡检 | 打开已选中模板的新建表单，保存后岗位默认暂停 | `ai:bot:query`、`ai:bot:edit`、`workflow:instance:list`，岗位 Agent 已启用且工具获准使用 |
| 合同 AI 评审 | 选择合同草稿，点击「AI 评审」查看记录，再按需发起评审 | `contract:contract:list`、`contract:contract:review`。分类树另需 `contract:category:list` |
| 合同模板 AI 起草 | 打开起草表单，选择分类并输入需求 | `contract:template:list`、`contract:category:list`、`contract:template:create`、`contract:template:version` |
| 流程批量诊断 | 勾选本页的流程实例，再点击「批量诊断」 | `workflow:instance:list`、`workflow:instance:query`、`workflow:callback:query` 和流程排查资格 |

找不到应用时，先刷新目录，核对操作租户、角色、套餐、目标配置和模块是否已部署。应用停用或撤权后旧收藏不会授予访问权限。打开目标页时重新检查当前目录，目标失效会提示重新选择。原业务接口继续校验对象权限及状态。

业务模块通过 `AgentDefinition.application()` 声明公开文案和所需权限，默认不登记。管理端在 `useApplicationEntry.ts` 将入口标识映射到固定的站内页面。新增入口时同时补齐映射、卡片动作和目标页校验。目录禁止返回提示词、凭据和业务正文。

---

## 3. 前端页面

「AI 管理」下有三个直接入口，其他页面按用途分组。目录随可见页面显示，原有链接和首页收藏继续使用原页面编号和路径。

| 分组 | 页面 | 路径 | 功能 |
|------|------|------|------|
| 直接入口 | 应用中心 | `views/ai/application` | 搜索有权使用的应用、维护个人收藏和查看最近使用 |
| 直接入口 | 智能对话 | `views/ai/chat` | 发送消息、流式回答、折叠思考过程、模型切换、历史会话、Agent 或团队选择、执行时间线和长期记忆管理 |
| 直接入口 | 人工待办 | `views/ai/agent/todo` | 按业务指定候选人办理写操作，或按权限办理通用工具审批 |
| 智能体与自动化 | 智能体管理 | `views/ai/agent/config` | 查看生效能力、比较配置差异、只读试跑、编辑模型与预算、管理技能、绑定个人知识库、维护租户工具白名单、启停 Agent |
| 智能体与自动化 | 智能体团队 | `views/ai/agent-team` | 角色技能绑定、Supervisor 提示词和模型、轮次上限、成员职责和工具白名单 |
| 智能体与自动化 | 定时任务 | `views/ai/agent/job` | 单 Agent 或团队的 Cron、启停、异步提交、执行记录、取消、失败重试和运行详情 |
| 智能体与自动化 | BOT 巡检 | `views/ai/bot` | 维护本人岗位、试跑、启停、查看额度与记录、取消、失败重试、草稿提审、汇报规则和收发记录 |
| 知识与技能 | 文档管理 | `views/ai/document` | 文档上传（pdf/docx/txt）、内容查看、摘要生成 |
| 知识与技能 | 租户技能 | `views/ai/tenant-skill` | 私有版本全流程、经验候选审阅与转稿、影响范围和本租户引用调整 |
| 知识与技能 | 平台技能 | `views/ai/skill` | 工作稿、对照试跑、审核、发布、按版本授权、引用管理和操作记录 |
| 运行监控 | 运行历史 | `views/ai/agent/run` | Agent 和团队运行记录、步骤明细和本人运行的经验提炼 |
| 运行监控 | 用量统计 | `views/ai/usage` | 按日期、模型和用户查看调用明细和汇总 |
| 平台设置 | 模型配置 | `views/ai/model` | 新增、编辑、启停、设置默认模型和探测模型状态 |
| 平台设置 | SQL 白名单 | `views/ai/sql-whitelist` | 维护 SQL 工具可查询的表 |

历史会话在智能对话内管理，独立会话页面 `views/ai/conversation` 不占用菜单入口。

前端接口定义见 `src/api/ai/` 下的 `application.ts`、`chat.ts`、`model.ts`、`document.ts`、`agent.ts`、`agentCapability.ts`、`bot.ts`、`skill.ts`、`agentTeam.ts`、`usage.ts` 和 `sql-whitelist.ts`。

---

## 4. API 端点

前缀 `/admin-api`，权限码格式 `ai:{entity}:{action}`。

### 4.1 AI 对话（AiChatController，10 个）

| 方法 | 路径 | 权限码 | 说明 |
|------|------|--------|------|
| POST | `/ai/chat/conversation` | `ai:chat:create` | 创建新对话 |
| GET | `/ai/chat/conversation/list` | `ai:chat:query` | 对话列表（分页，可按 modelId 过滤） |
| GET | `/ai/chat/conversation/{id}` | `ai:chat:query` | 对话详情 |
| GET | `/ai/chat/conversation/{id}/messages` | `ai:chat:query` | 对话消息列表 |
| POST | `/ai/chat/conversation/{id}/generate-title` | `ai:chat:edit` | AI 生成会话标题（仅占位标题生成一次，手动改名后调用无效） |
| PUT | `/ai/chat/conversation/{id}/title` | `ai:chat:edit` | 更新对话标题 |
| DELETE | `/ai/chat/conversation/{id}` | `ai:chat:delete` | 删除对话 |
| POST | `/ai/chat/message` | `ai:chat:create` | 发送消息（非流式） |
| POST | `/ai/chat/message/stream` | `ai:chat:create` | 发送消息（SSE 流式，`text/event-stream`） |

### 4.2 模型配置（AiModelController，11 个）

| 方法 | 路径 | 权限码 | 说明 |
|------|------|--------|------|
| GET | `/ai/model/available` | `ai:model:query` | 可用模型列表 |
| GET | `/ai/model/list` | `ai:model:query` | 所有模型配置 |
| GET | `/ai/model/{id}` | `ai:model:query` | 模型配置详情 |
| POST | `/ai/model` | `ai:model:add` | 新增模型配置 |
| PUT | `/ai/model/{id}/config` | `ai:model:config` | 配置模型（端点/密钥/参数） |
| PUT | `/ai/model/{id}/status` | `ai:model:config` | 更新模型启停状态 |
| PUT | `/ai/model/{id}/default` | `ai:model:switch` | 切换默认模型 |
| POST | `/ai/model/refresh` | `ai:model:config` | 刷新模型缓存（主动失效实例） |
| POST | `/ai/model/{id}/refresh` | `ai:model:config` | 刷新单个模型状态（健康探测） |
| POST | `/ai/model/refresh-all` | `ai:model:config` | 刷新所有模型状态 |
| DELETE | `/ai/model/{id}` | `ai:model:delete` | 删除模型配置 |

### 4.3 文档管理（AiDocumentController，5 个）

| 方法 | 路径 | 权限码 | 说明 |
|------|------|--------|------|
| POST | `/ai/document/upload` | `ai:document:upload` | 上传文档（multipart，pdf/docx/txt） |
| GET | `/ai/document/list` | `ai:document:query` | 文档列表（分页） |
| GET | `/ai/document/{id}` | `ai:document:query` | 文档详情（含解析内容） |
| POST | `/ai/document/{id}/summary` | `ai:document:analyze` | 生成文档摘要 |
| DELETE | `/ai/document/{id}` | `ai:document:delete` | 删除文档 |

### 4.4 Agent 编排（AiAgentController / AiAgentJobController）

| 方法 | 路径 | 权限码 | 说明 |
|------|------|--------|------|
| POST | `/ai/agent/chat/stream` | `ai:agent:run` | Agent/团队对话（SSE，`agentCode` 与 `teamCode` 二选一） |
| GET | `/ai/agent/config/list` | `ai:agent:query` | Agent 配置列表（可按 status 过滤） |
| PUT | `/ai/agent/config/{id}` | `ai:agent:config` | 更新全局配置，预览后以查询参数 `expectedRevision` 核对原值 |
| GET / PUT | `/ai/agent/config/{id}/access/tools` | `ai:agent:query`、`ai:agent:tools` | 读取工具上限与白名单，提交 `revision` 和完整 `codes` |
| GET / PUT | `/ai/agent/config/{id}/access/knowledge` | `ai:agent:query`、`ai:agent:knowledge`、`ai:document:query` | 查询个人知识库，提交 `revision` 和完整 `documentIds` |
| GET | `/ai/agent/config/{id}/access/documents` | 同知识库 | 按 `keyword` 检索本人可绑定的文档 |
| GET | `/ai/agent/config/{id}/access/citations/{stepId}/{index}` | 同知识库，另需 `ai:agent:run` | 以步骤和从 0 开始的序号重新核验来源 |
| GET | `/ai/agent/config/{id}/capabilities` | `ai:agent:query` | 生效能力，通用入口可指定 `scheduled=true` |
| POST | `/ai/agent/config/{id}/capabilities/preview` | `ai:agent:query`、`ai:agent:config` | 请求体为草稿，返回生效配置、差异、基准版本和试跑指纹 |
| POST | `/ai/agent/config/{id}/capabilities/trial` | `ai:agent:query`、`ai:agent:run`、`ai:agent:trial` | 提交 `fingerprint`、至多 1,200 字符的 `input` 及已声明的 `phase`。试跑草稿时另传 `draft` 并校验全局编辑权限 |
| GET | `/ai/agent/config/{id}/skills` | `ai:agent:config` | 读取当前有序引用、可用版本目录和绑定上限 |
| PUT | `/ai/agent/config/{id}/skills` | `ai:agent:config` | 原引用放入 `expected`，新引用放入 `bindings`。二者均为有序数组，传空的新数组表示全部解绑 |
| GET | `/ai/agent/run/list` | `ai:agent:query` | 运行记录分页（团队运行带 teamName） |
| GET | `/ai/agent/run/{id}` | `ai:agent:query` | 运行详情（含最终回答） |
| GET | `/ai/agent/run/{id}/steps` | `ai:agent:query` | 运行步骤明细（团队步骤含专家标识） |
| GET | `/ai/agent/conversations` | `ai:agent:query` | Agent 会话列表（按会话分组） |
| DELETE | `/ai/agent/conversation/{id}` | `ai:chat:delete` | 删除 Agent 会话 |
| GET | `/ai/agent/todo/list` | 业务候选人或原审批权限 | 当前用户可办理的待办，`assignedOnly=true` 只看业务指派 |
| POST | `/ai/agent/todo/{id}/approve` | 业务候选人或通用待办的 `ai:agent:approve` | 通过并恢复执行 |
| POST | `/ai/agent/todo/{id}/reject` | 业务候选人或通用待办的 `ai:agent:reject` | 驳回 |
| POST | `/ai/agent/data-lifecycle/clean` | `ai:agent:data-clean` | 手动清理运行数据 |
| GET | `/ai/agent/job/list`、`/ai/agent/job/{id}/executions` | `ai:agent:query` | 本租户任务列表、单个任务的执行记录分页 |
| POST/PUT/DELETE | `/ai/agent/job`、`/{id}`、`/{id}/status`（相对任务根路径） | `ai:agent:job:config` | 新增、编辑、删除与启停 |
| POST | `/ai/agent/job/{id}/executions` | `ai:agent:query`、`ai:agent:job:run` | 提交并返回执行编号 |
| POST | `/ai/agent/job/{id}/executions/{executionId}/cancel`、同路径下的 `retry` | `ai:agent:query`、`ai:agent:job:run` | 取消或为失败记录创建唯一后继 |
| POST | `/ai/agent/job/{id}/run` | `ai:agent:job:run` | 兼容同步调用，正常返回 Agent 运行对象 |

### 4.5 Agent 团队（AiAgentTeamController，5 个）

| 方法 | 路径 | 权限码 | 说明 |
|------|------|--------|------|
| GET | `/ai/team/list` | `ai:team:query` | 团队列表（含成员聚合，agentCode/agentName 回显） |
| GET | `/ai/team/{id}` | `ai:team:query` | 团队详情 |
| POST | `/ai/team` | `ai:team:add` | 新增团队（含成员整体保存） |
| PUT | `/ai/team/{id}` | `ai:team:edit` | 更新团队（成员全删全插重建） |
| DELETE | `/ai/team/{ids}` | `ai:team:remove` | 删除团队（级联删成员） |

### 4.6 平台技能中心

所有接口要求 `ai:skill:query`，下表列出额外权限。工作稿修订号 `revision` 随保存、试跑和流转递增，发布序号仅在发布时递增。修改绑定另需 `ai:agent:config`。

| 方法 | 路径 | 额外权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/ai/skill/list` | 无 | 按名称或编码、工作稿状态分页 |
| GET | `/ai/skill/{id}` | 无 | 工作稿、试跑、发布版本和操作记录 |
| POST | `/ai/skill/generate` | `ai:skill:edit` 和 `ai:skill:trial` | 传入 `goal`，返回运行编号、状态和通过验收的四项技能内容，不保存 |
| POST | `/ai/skill` | `ai:skill:edit` | 新建时修订号为 0 |
| PUT | `/ai/skill/{id}` | `ai:skill:edit` | 指定修订号保存工作稿 |
| POST | `/ai/skill/{id}/trial` | `ai:skill:trial` | 对照试跑，调用失败后不自动重试 |
| POST | `/ai/skill/{id}/submit` | `ai:skill:edit` | 核验试跑指纹和基准后送审 |
| POST | `/ai/skill/{id}/review` | `ai:skill:review` | 提交修订号、指纹、审核结果和意见 |
| POST | `/ai/skill/{id}/publish` | `ai:skill:publish` | 发布并返回固定版本引用 |
| GET | `/ai/skill/{id}/versions/{ref}/impact` | 无 | 返回绑定、在途运行及确认用的范围摘要 |
| POST | `/ai/skill/{id}/versions/{ref}/disable` | `ai:skill:publish` | 指定原因和 `impactHash` 停用 |
| POST | `/ai/skill/{id}/versions/{ref}/withdraw` | `ai:skill:withdraw` | 指定原因和 `impactHash` 紧急撤回 |
| GET | `/ai/skill/{id}/versions/{ref}/grants` | `ai:skill:grant` | 平台管理员查看此版已授权租户 |
| PUT | `/ai/skill/{id}/versions/{ref}/grants` | `ai:skill:grant` | 平台管理员传入 `tenantId` 与 `granted` 授权或撤销 |

### 4.7 租户技能与角色绑定

私有版本沿用 [4.6](#46-平台技能中心) 除分发以外的接口、修订号和审核要求，路径前缀改为 `/ai/tenant-skill`，权限前缀改为 `ai:tenant-skill:`。每个操作均需 `query`，再按职责分配 `edit`、`trial`、`review`、`publish` 或 `withdraw`。私有版本不能跨租户分发。

绑定接口需要 `ai:tenant-skill:query` 和 `ai:tenant-skill:bind`。独立 Agent 另需 `ai:agent:query`，此时 `teamId=0`。团队角色另需 `ai:team:edit`，其中 `agentId=0` 代表主管，专家用所属 Agent 编号。团队列表需 `ai:team:query`。后端同时检查团队归属和成员身份。

| 方法 | 路径 | 请求或返回 |
| --- | --- | --- |
| GET | `/ai/tenant-skill/bindings/{teamId}/{agentId}` | 返回继承状态、已选引用、当前可选目录和数量上限 |
| PUT | `/ai/tenant-skill/bindings/{teamId}/{agentId}` | 提交原状态 `expectedInherited`、`expected` 和新值 `inherit`、`bindings`。原状态或顺序变化时返回冲突，刷新后重试 |

### 4.8 BOT 巡检

所有接口均需 `ai:bot:query`，记录和实例同时校验租户及负责人。执行权限包括 `ai:bot:run`、`ai:agent:run` 和 2.16 所列的业务授权。打开关联运行详情另需 `ai:agent:query`。

| 方法 | 路径 | 额外权限和行为 |
| --- | --- | --- |
| GET | `/ai/bot/templates`、`/ai/bot/list` | 模板目录、本人岗位分页。岗位支持 `keyword`、`state` 筛选 |
| POST / PUT | `/ai/bot`、`/ai/bot/{id}` | `ai:bot:edit`。新建 `revision=0`，编辑须传当前版本 |
| PUT | `/ai/bot/{id}/schedule` | `ai:bot:toggle`。提交 `revision`、`enabled`。仅启用时另需执行权限 |
| POST | `/ai/bot/{id}/trial` | 执行权限。传 `revision`，返回尝试编号 |
| GET | `/ai/bot/{id}/executions` | 按提交倒序分页返回窗口、尝试、额度及关联运行，不含草稿 |
| GET | `/ai/bot/{id}/executions/{executionId}/draft` | 执行权限。仅返回已成功记录的正文 |
| POST | `/ai/bot/{id}/executions/{executionId}/cancel` | `ai:bot:run`。可取消排队或在途巡检 |
| POST | `/ai/bot/{id}/executions/{executionId}/retry` | 执行权限。传当前 `revision`，仅允许失败记录生成后继 |

### 4.9 BOT 汇报

以下接口均需 `ai:bot:query` 和 [2.18 所列授权](#218-bot-汇报)。服务端从当前身份取得租户与负责人，从原巡检取得正文。分页接受 `pageNum` 和 `pageSize`，默认每页 20 条。

| 方法 | 路径 | 行为 |
| --- | --- | --- |
| GET / PUT | `/ai/bot/{id}/report-rule` | 查询或保存规则。传岗位 `revision`、`enabled`、`reviewerId`、`recipientId`。`threshold` 与 `escalationId` 须同时提供或同时省略。保存后岗位版本递增 |
| POST | `/ai/bot/{id}/executions/{execution}/reports` | 传 `reviewerId`、`recipientId`，返回汇报编号 |
| GET | `/ai/bot/reports/outbox` | 本人发起的汇报摘要及审批进度 |
| GET | `/ai/bot/reports/inbox` | 本人已收到的汇报摘要 |
| GET | `/ai/bot/reports/{id}` | 按汇报编号读取已收到的纯文本 |
| GET | `/ai/bot/reports/review/{runId}` | 指定审批人按审批运行编号预览待审正文 |

通过与驳回复用 `POST /ai/agent/todo/{id}/approve` 和 `POST /ai/agent/todo/{id}/reject`，这里的 `id` 是待办编号。

### 4.10 长期记忆

所有操作以当前账号和业务租户为准。`scope` 只接受 `PERSONAL` 或 `TENANT`，权限见[长期记忆](#219-长期记忆)。不提供指定其他账号、跨租户或直接召回原文的接口。

| 方法 | 路径 | 行为 |
| --- | --- | --- |
| GET / PUT | `/ai/memory/setting` | 获取或提交 `enabled` 与 `revision`。尚未设置时版本为 0 |
| GET | `/ai/memory/list` | 按 `scope`、`pageNum`、`pageSize` 查询条目，含来源、版本及过期时间 |
| GET | `/ai/memory/history` | 分页查询本人的采纳与使用记录 |
| POST | `/ai/memory/suggest/{runId}` | 根据本人成功的对话运行生成建议，无请求体。返回 `content` 和 `keyword`，无合适建议时均为空字符串。模型调用限时 20 秒，不写入记忆 |
| POST | `/ai/memory/suggest/reply/{replyId}` | 传入普通对话助手回复的主键，无请求体。按 `parent_message_id` 在同一会话查找本人原问题，返回与运行提取相同的建议，不写入记忆 |
| POST | `/ai/memory/{scope}` | 传 `content`、`keyword`、`validDays`、`revision=0`、`confirmed=true`。个人偏好可选填 `sourceRunId` 或 `sourceReplyId`，两者互斥 |
| PUT | `/ai/memory/{scope}/{id}` | 按当前版本修正并重新确认，保持来源及范围不变 |
| DELETE | `/ai/memory/{scope}/{id}` | 携带查询参数 `revision` 删除指定版本。并发冲突后请刷新再核对 |

### 4.11 经验复用

所有接口使用登录账号和当前业务租户，权限组合见[经验复用](#220-经验复用)。`runId` 为运行编号，`id` 为候选编号。`fingerprint` 取自所见方法，提交和审阅均不接受客户端传入的正文。

| 方法 | 路径 | 行为 |
| --- | --- | --- |
| GET | `/ai/experience/run/{runId}` | 预览或查看本人原候选。首次预览没有候选编号 |
| POST | `/ai/experience/run/{runId}` | 提交 `accepted=true` 和 `fingerprint`，服务端复算预览后登记 |
| POST | `/ai/experience/{id}/withdraw` | 本人撤回待审候选 |
| GET | `/ai/experience/statistics` | 返回当前租户的候选总数 `total`、各状态数量 `pending`、`adopted`、`rejected`、`withdrawn` 及本人可审阅数 `reviewable`，不受筛选和分页影响 |
| GET | `/ai/experience/list` | 本租户队列，支持 `state`、`pageNum`、`pageSize`，每页默认 20 条 |
| POST | `/ai/experience/{id}/reject` | 提交 `fingerprint` 和 `reason`，原因使用 `ai_experience_reason` 字典 |
| POST | `/ai/experience/{id}/adopt` | 提交 `fingerprint` 和 `code`，创建私有工作稿并返回技能编号。并发处理冲突时刷新队列 |

### 4.12 应用中心

所有接口均需 `ai:application:query`，只操作登录人当前租户内的偏好。`key` 为目录返回的原始标识，失效或越权的标识统一返回 404。

| 方法 | 路径 | 行为 |
| --- | --- | --- |
| GET | `/ai/application/list` | 返回可见入口 `entries`、有序收藏 `favorites` 和最近使用 `recent`。分类字典为 `ai_application_category` |
| PUT | `/ai/application/favorite` | 传 `key` 和布尔值 `favorite`。重复收藏保留原顺序，取消收藏保留访问历史 |
| POST | `/ai/application/visit` | 传 `key`。目标页成功进入后更新访问时间，不触发业务动作 |

---

## 5. 配置项

`forge.ai.agent.schedule-poll-ms` 控制通用任务、岗位和待提审事件的扫描间隔，未设置时兼容 `forge.ai.agent.bot-poll-ms`，默认 5000 毫秒，首次扫描延迟 15 秒。扫描只返回路由编号和截止时间。已过期记录在调度线程中加锁核对并收尾，不能启动模型。异步执行复用有界的 `agentTaskExecutor`。Quartz 继续按原 Cron 登记通用任务。

`application.yml`（前缀 `ai`，绑定 `AiModuleConfig`）：

```yaml
ai:
  enabled: ${AI_ENABLED:true}                        # 模块开关
  client:
    connect-timeout: ${AI_CLIENT_CONNECT_TIMEOUT:5000}   # 上游连接超时（毫秒）
    read-timeout: ${AI_CLIENT_READ_TIMEOUT:60000}       # 上游读超时（毫秒），流式响应需较大缓冲（16MB）
  models:
    default-model: ${AI_DEFAULT_MODEL:deepseek-chat}     # 默认模型编码（按 modelName/modelCode 匹配）
    default-temperature: ${AI_DEFAULT_TEMPERATURE:0.7}   # 模型未配置温度时的默认值
    default-max-tokens: ${AI_DEFAULT_MAX_TOKENS:4096}    # 模型未配置 maxTokens 时的默认值
```

模型实例由 `OpenAiChatModelFactory` 经官方 OpenAI Java SDK 装配（sync+async 双 client，`maxRetries=2`），读超时来自 `ai.client.read-timeout`；Spring AI 2.0 起 ChatModel 不再内部执行工具，toolCalls 由 Agent 图路由接管执行。

---

## 6. 数据库表结构

| 表 | 说明 | 关键字段 |
|----|------|---------|
| `ai_model_config` | **唯一模型配置源** | `model_name`、`model_code`、`provider`、`api_endpoint`（base-url）、`api_key`、`max_tokens`、`temperature`、`context_window`、`input_price`/`output_price`、`is_default`、`status` |
| `ai_application_preference` | 本人应用收藏与最近使用 | `tenant_id`、`user_id`、`app_key` 唯一，`favorite_time` 和 `visit_time` 独立。通用 SQL 目录禁止读取 |
| `ai_chat_conversation` | 对话会话 | `conversation_id`（业务ID）、`user_id`、`model_id`、`title`、`summary`、`total_messages`、`total_tokens`、`total_cost`、`last_message_time` |
| `ai_chat_message` | 对话消息 | `message_id`、`conversation_id`、`role`（user/assistant）、`content`、`reasoning_content`（思考过程，思考模型才有）、`input_tokens`/`output_tokens`、`cost`、`model_id`、`parent_message_id`、`metadata`、`status`、`error_msg` |
| `ai_document` | 文档 | `attachment_id`（关联附件）、`file_name`、`content`（解析文本）、`summary`、`model_name`、`status`、`error_message` |
| `ai_api_usage` | 用量统计 | `user_id`、`model_id`、`usage_date`、`request_count`、`success_count`/`failure_count`、`total_input_tokens`/`total_output_tokens`、`total_cost`、`avg_response_time` |
| `ai_skill` | 全局技能与当前工作稿 | `skill_code`、`revision`、`content_hash`、`state`、`trial_report`、`latest_version` |
| `ai_skill_version` | 每个发布版本的只读内容及可用状态 | `skill_ref`、`skill_code`、`version_no`、`content_hash`、`state` |
| `ai_skill_audit` | 平台技能操作记录 | `skill_code`、`revision`、`action_code`、`skill_ref`、`content_hash`、`trial_report`、`comment_text`、`create_by` |
| `ai_tenant_skill` | 私有工作稿 | `tenant_id`、`skill_code`、`revision`、`state`、`trial_report` |
| `ai_tenant_skill_version` | 私有发布版本 | `tenant_id`、`skill_ref`、`version_no`、`content_hash`、`state` |
| `ai_tenant_skill_audit` | 租户操作与审核记录 | `tenant_id`、`skill_code`、`action_code`、`create_by` |
| `ai_skill_grant` | 平台固定版本的分发记录 | `tenant_id`、`skill_ref`、`granted` |
| `ai_tenant_skill_binding` | 独立 Agent、团队主管和专家的选择 | `tenant_id`、`team_id`、`agent_id` 联合唯一，`bindings` 存有序引用 |
| `ai_bot` | 本人巡检岗位 | 租户、负责人、固定模板、名称、调度状态、首个时刻、周期、静默区间、额度、下一窗口及配置版本 |
| `ai_bot_execution` | 触发尝试和额度流水 | `tenant_id`、`bot_id`、`window_time`、`attempt_no` 联合唯一。记录触发方式、配置版本、预算日与占用状态、运行编号、截止时间、终态及私有草稿 |
| `ai_agent_access` | 租户工具白名单与个人文档集合 | `tenant_id`、`agent_id`、`user_id` 联合唯一。用户编号 0 存工具编码，正数存本人文档编号。`revision` 防止并发覆盖 |
| `ai_agent_config` | 按编码唯一的全局 Agent 配置 | `agent_code`、`graph_key`（编排图）、`system_prompt`、`user_prompt_template`、`model_bindings`（节点→模型）、`skill_bindings`（有序技能版本）、`execution_mode`、`allowed_sources`、`allowed_tools`、`max_steps`、`tools_per_step`、`timeout_seconds`、`status` |
| `ai_agent_team` | Agent 团队（多 Agent 协作） | `team_code`、`supervisor_prompt`（主管调度规则）、`model_bindings`（supervisor/summary）、`max_rounds`、`status` |
| `ai_agent_team_member` | 团队成员 | `team_id`、`agent_id`（引用 ai_agent_config）、`member_role`（职责，注入主管提示词）、`allowed_tools`（历史空值或空数组继承，非空数组指定编码，`{"mode":"NONE"}` 禁用）、`max_steps`、`sort_order` |
| `ai_experience` | 脱敏经验与采纳记录 | `tenant_id`、`run_id` 唯一。记录验收人、方法指纹、审阅结果和私有工作稿编号、编码及初始指纹 |
| `ai_agent_run` | 运行记录 | `agent_id`（团队运行为 NULL）、`team_id`、`conversation_id`、`trigger_type`、`status`（RUNNING/WAITING_APPROVAL/SUCCEEDED/INVALID_OUTPUT/FAILED/CANCELLED）、`execution_profile`（技能、规则指纹与业务预算）、`final_answer` |
| `ai_agent_run_step` | 运行步骤明细 | `run_id`、`node_name`、`step_type`（LLM/TOOL/MULTIMODAL/INTERRUPT/SUPERVISOR）、`tool_name`、`step_output`（含专家标识）、`tokens_in/out`、`duration_ms` |
| `ai_agent_todo` | 人工审批待办 | `run_id`、`content`（待执行内容）、`approver_ids`、`status`（PENDING/APPROVED/REJECTED）、`handler_*` |
| `ai_agent_operation` | 经业务审批的写命令 | `run_id`（幂等键）、`tenant_id`、`agent_code`、`command_version`、`command_json`、`status`、`attempts`、`next_attempt` |
| `ai_agent_approval_resume` | 对话和团队的工具审批恢复队列 | `todo_id`（恢复幂等键）、`run_id`、决定、租约和领取次数，执行或收尾完成后移除 |
| `ai_agent_task` | 用户提交的后台长任务 | `task_type`、业务范围、发起人、活跃分组、进度、租约、输入、检查点、结果 |
| `ai_agent_checkpoint` | 检查点（LangGraph4j） | `run_id`、`thread_id`、`checkpoint_id`、`state`（状态快照 JSON）——审批恢复依据 |
| `ai_agent_job_execution` | 通用任务执行流水 | `tenant_id`、`job_id`、`window_time`、`attempt_no` 唯一，记录触发人、状态、运行编号和截止时间 |
| `ai_agent_job` | Agent 定时任务 | `agent_code`/`team_code`（二选一）、`input_template`（{date} 等占位符）、`cron_expression`、`sys_job_id` |

---

## 7. 模型配置指南

### 7.1 各 provider 端点示例（`api_endpoint` 存 base-url）

| provider | api_endpoint |
|----------|--------------|
| deepseek | `https://api.deepseek.com/v1` |
| qwen | `https://dashscope.aliyuncs.com/compatible-mode/v1` |
| glm | 智谱开放平台 OpenAI 兼容端点 |
| ernie | `https://qianfan.baidubce.com/v2` |

### 7.2 新增模型步骤

1. 前端「AI 模型管理」页新增，或直接 `POST /admin-api/ai/model`：填 `modelName`（展示名）、`modelCode`（上游模型编码，如 `deepseek-chat`）、`provider`、`apiEndpoint`、`apiKey`
2. 如需设为默认：`PUT /ai/model/{id}/default`
3. 用「刷新状态」（`POST /ai/model/{id}/refresh`）做健康探测（`max_tokens=1` 试调），确认可用

### 7.3 数据库升级

全新安装使用 `sql/init-ai.sql`。存量库按版本执行增量脚本。此次升级须先确认 `ai_api_usage.tenant_id` 已存在，再执行 `V2026120801__ai_usage_tenant_key.sql` 与 `V2026120802__ai_model_health.sql`。旧状态 2 的模型迁移为停用且连接异常，平台管理员可探测后手动启用。业务 Agent 审批需要随后执行 `V2026120803__agent_approved_operations.sql`。旧租户用量已经合并的计数保留在原记录。

旧库的 `ai_agent_run_step` 若使用 `error_msg`，执行 `sql/upgrade-20261209-agent-run-step-error-column.sql` 统一为 `error`，保留步骤历史和错误信息。

部署技能版本前，已有库需先具备 `ai_agent_run.execution_profile`，再执行 [技能绑定升级 SQL](../../sql/upgrade-20261216-agent-skills.sql)。该脚本与 AI 模块的 `V2026121601__agent_skills.sql` 等价，选择其一执行即可。新增列默认空值，不会自动启用任何技能。

在此基础上执行 [平台技能中心升级 SQL](../../sql/upgrade-20261216-skill-center.sql) 或等价的 `V2026121602__skill_center.sql`。脚本创建三张全局表、两个字典和菜单权限（编号 350 至 355），默认授权角色 1。自定义租户配置覆盖全局表名单时，保留 `ai_skill`、`ai_skill_version`、`ai_skill_audit`。先升级数据库，再更新全部后端节点和管理端。按职责分配查询、编辑、试跑、审核、发布和撤回权限，重新登录后验证菜单和字典。待所有节点完成升级后再开始绑定平台技能。

继续执行 [租户与团队升级 SQL](../../sql/upgrade-20261216-tenant-skills.sql) 或等价的 `V2026121603__tenant_skills.sql`。新库使用 `sql/init-ai.sql`。新增五张表都参与租户隔离，切勿放入全局表名单。菜单 356 为平台分发，357 至 363 为租户技能及操作，脚本仅为角色 1 建立关联。按租户套餐和角色分配租户菜单与[操作权限](#47-租户技能与角色绑定)，重新登录后核对。升级不会自动授权技能或改写已有绑定。数据库和所有后端节点升级完成后再开放管理端入口。

2A 执行 [Agent 能力配置升级 SQL](../../sql/upgrade-20261216-agent-capabilities.sql) 或模块迁移 `V2026121604__agent_capabilities.sql`。脚本只在 Agent 管理下新增按钮 364，并为角色 1 建立关联，不改表、不改绑定。需要试跑的人员须具备查询、运行和试跑权限。多租户部署还需在套餐和角色中开放相应菜单，重新登录后验证。

2B 在 2A 后执行[知识与工具升级 SQL](../../sql/upgrade-20261216-agent-knowledge.sql) 或模块迁移 `V2026121605__agent_knowledge.sql`。新增 `ai_agent_access`、`ai_tool_risk` 字典以及角色 1 的按钮 365、366。先完成所有节点升级，再按需分配套餐与角色权限。旧版服务不会检查白名单，避免新旧节点混用。上线前处理使用旧文档工具的在途审批。

3A 在 2B 后、启动新版后端前，手动执行 [BOT 试点升级 SQL](../../sql/upgrade-20261216-bot-pilot.sql) 或等价的 `V2026121606__bot_pilot.sql`。两张新表都参与租户隔离。脚本写入 4 类字典及菜单 367 至 370，默认只关联角色 1，不创建岗位。升级所有节点后按需给套餐与角色分配权限，重新登录。确认工作流模块已启用、岗位 Agent 有可用的文本决策模型，再按[试点步骤](ai-upgrade-plan.md#3a-试点验收步骤)验证。

3A+ 先备份并暂停相关 Cron 和岗位，待旧节点的在途工作结束后，手动执行[统一调度升级 SQL](../../sql/upgrade-20261216-schedule-execution.sql) 或等价的 `V2026121607__schedule_execution.sql`。新增租户表 `ai_agent_job_execution` 和两个字典 `ai_job_trigger`、`ai_job_execution_state`。保留原任务、最近运行编号、角色授权和 BOT 数据。旧运行仍在运行历史查看，不推算历史窗口。全部节点更新后部署管理端，按原启用清单恢复调度，避免旧节点直接执行与新节点入队并行。详见[升级计划](ai-upgrade-plan.md#4-验证发布与回退)。

3B 在 3A+ 后备份并执行 [BOT 汇报升级 SQL](../../sql/upgrade-20261217-bot-reports.sql) 或等价的 `V2026121701__bot_reports.sql`。新增租户表 `ai_bot_report_rule`、`ai_bot_report` 和字典 `ai_bot_report_event`、`ai_bot_report_state`。菜单 367 下新增 371 提交汇报、372 审批汇报、373 接收汇报。默认仅关联编号 1 的 `SUPER_ADMIN` 角色，不为套餐或其他角色授权。核对预留编号是否冲突，所有节点升级后再按[身份分工](#218-bot-汇报)分配套餐、菜单和角色权限，重新登录。旧岗位规则默认关闭，无需回填历史记录。参见[验收与回退](ai-upgrade-plan.md#4-验证发布与回退)。

4A 先备份，旧库在启动新后端前执行[长期记忆升级 SQL](../../sql/upgrade-20261217-ai-memory.sql) 或等价的 `V2026121702__ai_memory.sql`。新库使用 `sql/init-ai.sql`。新增 `ai_memory`、`ai_memory_setting`、`ai_memory_audit` 和两类字典。智能对话菜单 301 下新增 374 使用长期记忆和 375 发布租户事实。默认只关联编号 1 的 `SUPER_ADMIN` 角色，不扩展套餐。各节点升级完成后，按需为套餐和角色分配权限，重新登录。旧会话不导入，旧账号不开启。上线前按[试点验收步骤](ai-upgrade-plan.md#4a-试点验收步骤)复核隔离和退出效果。

4B 在 4A 后备份，执行[经验复用升级 SQL](../../sql/upgrade-20261217-ai-experience.sql) 或等价的 `V2026121703__ai_experience.sql`。新增 `ai_experience`、两类字典和按钮 376 验收并提交经验、377 审阅租户经验，分别位于运行历史 334 和租户技能 357。默认只关联编号 1 的 `SUPER_ADMIN`，不扩展套餐或回填历史。所有节点升级后，为套餐和角色按需授权并重新登录。请用不同账号[验收提交和审阅](ai-upgrade-plan.md#4b-试点验收步骤)。

**AI 菜单分组**　新库直接使用 `sql/init-ai.sql`。旧库在上述升级完成后备份菜单、角色菜单和套餐菜单，执行[菜单分组 SQL](../../sql/upgrade-20261217-ai-menu-groups.sql) 或等价的 `V2026121704__ai_menu_groups.sql`。升级仅根据已授权页面补齐角色和套餐的上级目录。已有用量统计保留原编号和授权，旧库缺少该页面时仅登记，按需分配 `ai:usage:query`。刷新服务端的 `menu` 缓存并重新登录，核对[页面分组](#3-前端页面)。仅有人工待办权限的账号应只看到人工待办。

**普通对话添加个人偏好**　新库使用 `sql/init-ai.sql`。已有 4A 的旧库先备份，在更新后端前执行[普通对话来源升级 SQL](../../sql/upgrade-20261217-ai-memory-reply.sql) 或等价的 `V2026121705__ai_memory_reply.sql`。给 `ai_memory` 增加可空的 `source_reply_id`，已有条目保持原样。确认和修正操作在 `ai_memory_audit.reply_id` 记录普通回复编号，只有 `RECALL` 事件表示该轮使用了记忆。

**5A-1 应用中心**　新库使用 `sql/init-ai.sql`。旧库备份后在部署前执行[应用中心增量脚本](../../sql/upgrade-20261217-ai-application.sql)或等价的 `V2026121706__ai_application.sql`。脚本登记应用分类、偏好表和 `/ai/application` 菜单。预留菜单编号 385 被占用时自动分配。默认仅授权内置平台角色。按需为租户套餐和角色配置「应用中心」及[各目标权限](#221-应用中心)，刷新菜单与字典缓存并重新登录。回退时撤销应用中心授权，保留个人偏好表，原业务入口可独立使用。

`bash scripts/check-ai-mysql.sh` 使用隔离 MySQL 8.0 容器验证空库与旧库升级。已有本机 MySQL 可用 `--native` 启动临时实例。Jenkins 会运行同一脚本。

### 7.4 修改配置的生效方式

`ai_model_config` 变更后模型实例按**配置指纹**自动失效重建（见 2.4），也可调 `POST /ai/model/refresh` 主动刷新缓存，**无需重启应用**。

### 7.5 业务 Agent 模型验收

可选评测使用隔离测试库与虚构数据，向指定模型评估合同标题、合同模板和流程诊断。设置 `FORGE_AGENT_EVAL_ENABLED=1`、`FORGE_AGENT_EVAL_ENDPOINT`、`FORGE_AGENT_EVAL_MODEL` 和 `FORGE_AGENT_EVAL_API_KEY` 后执行下列命令。通过 `FORGE_AGENT_EVAL_REPEATS` 调整重复次数，默认每个场景三次。每个场景输出通过率、无效输出次数、P95 耗时和 token 用量，模型缺少用量统计时可查看 `usageSamples`。

```sh
mvn -f apps/forge-server/pom.xml -pl forge-server -am -Dmaven.test.skip=false \
  -Dtest=BusinessAgentIntegrationTest#evaluateConfiguredProvider -Dsurefire.failIfNoSpecifiedTests=false test
```

---

## 8. 安全注意事项

- 模型密钥由 MyBatis 类型处理器加密保存，模型管理接口只返回掩码。多租户部署下，模型、Agent 配置和 SQL 白名单的写入由平台管理员授权。
- 文档详情、列表和检索根据当前用户授权范围读取。无用户身份的定时任务无法通过通用文档工具检索私有文档。
- 流式接口在服务端记录本轮消息和终态，浏览器断开时终止订阅。审批中的检查点由清理任务保留至运行终态。

- 权限码清单：`ai:chat:{create|query|edit|delete}`、`ai:model:{query|add|config|switch|delete}`、`ai:document:{upload|query|analyze|delete}`

---

## 9. 故障排查

| 现象 | 排查方向 |
|------|---------|
| 对话返回"无可用模型" | `ai_model_config` 无 `status=1` 记录；或默认模型编码（`ai.models.default-model`）配置错误 |
| 模型调用超时 | 上游网络/代理；调大 `ai.client.read-timeout`（流式长回答需要更长的读超时） |
| 流式响应中断且无 [DONE] | SSE 帧出现 `{"error":true,...}`；查看服务端日志上游报错（apiKey 无效、余额不足、模型编码错误） |
| 文档上传报"仅支持 pdf/docx/txt" | `TikaDocumentParser` 扩展名白名单限制（`SUPPORTED_EXTENSIONS`） |
| 任务只显示摘要或点击后提示「运行记录不存在」 | 刷新执行记录，核对当前租户、查询权限和该次执行的发起人。检查任务、`ai_agent_job_execution` 和运行记录是否仍有关联。升级前缺少执行记录的历史运行可由有权管理员在「运行历史」中查询。 |
| Quartz 成功但未得到回答 | 查「Agent 任务 → 记录」中的跳过原因、排队状态、审批移交和关联运行。持续排队时检查 `ai_agent_job_execution` 迁移、扫描日志和工作池。 |
| BOT 未按时执行或没有草稿 | 先核对下一窗口、静默和今日额度，再查巡检记录。失败时查关联运行、负责人权限和岗位工具白名单。停用或撤权后重新启用需再次确认。没有模板时检查工作流模块是否已部署。 |
| 无法提炼或采纳经验 | 确认运行属于本人且有成功的模型步骤。审阅人检查当前租户和编辑权限、提交人是否为本人、来源是否已删除、编码是否占用，再刷新队列。 |
| 记忆未生效 | 检查操作租户、本人开关、入口与使用权限、触发词、过期时间和输入预算，再看「使用记录」。纠错或重新开启后请发起新对话轮次。 |
| BOT 汇报未送达 | 先看「我的提审」。无记录时核对是否为已开启规则的成功周期巡检。待审批时由指定成员办理，待投递时核对命令轮询和审批运行。失败时检查岗位版本、三方授权和原草稿。达到升级阈值仅投递给升级接收人。 |
| 文档管理有记录，个人知识库搜索不到 | 确认是本人在当前租户上传的文档，且 `ai_document.status = 1`（已完成）。处理中（0）和失败（2）的文档不能绑定或检索，管理员也不能绑定他人的文档。 |
| 摘要生成失败 | 检查文档 `content` 是否解析成功（`ai_document.status`/`error_message`），以及默认模型可用性 |
| 修改配置后行为未变 | 调 `POST /ai/model/refresh` 主动失效模型实例缓存 |
| 运行状态 WAITING_APPROVAL | 专家/Agent 要执行高危工具（如 `sql_query`）被中断，去「人工待办」审批；通过后自动恢复执行 |
| 团队运行 FAILED，错误含"输出被 max_tokens 截断" | 思考类模型（如 GLM-4.7-FlashX）推理耗尽 token 预算，多轮后 prompt 变长更易触发；Supervisor/决策模型建议绑定非思考模型或调大 `max_tokens`，也可配置同类型备用模型走故障转移 |
| 团队运行 FAILED，提示"决策模型未绑定" | 成员引用的 Agent 未配置 `model_bindings.decision`；在 Agent 管理页为该 Agent 绑定 text 模型 |
| 团队对话不保存历史 | 发送时未归属会话（历史版本缺陷已修复）；确认前端为懒创建会话后的版本 |
| 审批后前端无响应 | 先按同一运行编号核对「执行记录」中的审批状态与运行结果。若审批已办理且运行长期未结束，再检查持久化恢复队列的租约、领取状态和前端刷新情况 |

---

## 10. 测试运行说明

在仓库根目录运行 `pnpm run check:backend` 可覆盖服务端集成、Quartz 分派和架构检查，`pnpm run check:frontend` 覆盖管理端组件测试、类型及静态检查。仅运行 AI 模块单元测试时使用下列命令。

```bash
# 在 apps/forge-server 目录下
mvn test -pl forge-module-ai/forge-module-ai-biz -am -Dmaven.test.skip=false
```

| 测试类 | 覆盖 |
|--------|------|
| `ExperienceIntegrationTest`（forge-server） | 脱敏预览、验收指纹、权限分离、版本追溯、并发审阅与采纳回滚 |
| `QuartzScheduleTest`、`ScheduleDispatcherTest` | 可信计划时刻、原回调兼容、来源轮换与池满后重新投递 |
| `JobScheduleIntegrationTest`、`AgentJobTaskTenantTest` | 同步与异步、租户与身份、并发领取、超时、撤权、取消、审批恢复、团队目标切换及失败重试 |
| `BotPilotIntegrationTest`（forge-server） | 真实工作流查询与模拟模型、租户与身份、窗口并发、额度、重试、取消及草稿鉴权 |
| `OpenAiChatModelFactoryTest` | 模型实例构建与指纹缓存失效 |
| `SpringAiLlmClientTest` | 门面非流式/流式调用 |
| `AiModelResolverTest` | 三级回退解析逻辑 |
| `DocumentSummarizerTest` | 摘要 prompt 模板与风格选择 |
| `TikaDocumentParserTest` | 文档解析与格式白名单 |

---

*文档版本：v1.3*
*最后更新：2026-12-16*
