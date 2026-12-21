# Agent 开发指南

在业务页面新增 AI 摘要、证据诊断或审批建议时，在所属业务模块注册定义，复用 AI 模块的模型选择、运行记录和结果校验。需要在「AI 对话」中开放助手，或让团队、定时任务使用它时，走通用对话配置入口。

## 1. 选择接入方式

| 需求 | 接入入口 | 仓库示例 |
| --- | --- | --- |
| 根据已授权的业务数据生成摘要或建议 | `AgentDefinition<I, R>` + `AgentRuntime.runOn` | [流程实例进度摘要](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/framework/ai/WorkflowProgressAgent.java) |
| 运行中查询当前资源的证据 | 在 `AgentDefinition` 中绑定 `TypedReadTool` | [流程终态回调诊断](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/framework/ai/WorkflowDiagnosisAgentAdapter.java) |
| 根据模型建议生成待办，审批通过后修改业务数据 | `ApprovedAgent<I, R, C>` | [合同标题建议](../../apps/forge-server/forge-module-contract/forge-module-contract-biz/src/main/java/com/forge/modules/contract/framework/ai/ContractTitleAgent.java) |
| 批量或分阶段执行，保存进度并支持重试 | `AgentTaskDefinition<I, C, R>` + `AgentTaskRuntime.submit` | [流程批量诊断](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/framework/ai/WorkflowBatchDiagnosisTask.java)、[合同分章起草](../../apps/forge-server/forge-module-contract/forge-module-contract-biz/src/main/java/com/forge/modules/contract/framework/ai/ContractDraftTaskDefinition.java) |
| 创建支持手动试跑和周期执行的只读巡检岗位 | [注册 BOT 岗位模板](#35-注册-bot-岗位模板) | 流程积压巡检、GitHub 项目巡检 |
| 在 AI 对话、Agent 团队或定时任务中使用 | `ai_agent_config` 的 `LEGACY` 配置，按 `graph_key` 选择编排图 | [内置对话助手配置](../../sql/init-ai.sql)、[Agent 编排架构](../modules/ai-module.md#26-agent-编排架构langgraph4j) |

单次文本生成或结构化决策也可以直接使用 `AiTextRuntime.generate`。流程 AI 审批和路由采用这个入口。[模型选择与业务接入](../modules/ai-module.md#23-模型选择与业务接入)

## 2. 开发只读业务 Agent

### 2.1 引入公共契约并注册定义

在所属 `forge-module-<业务>-biz` 的 `pom.xml` 中引入 `forge-module-ai-api`。实现类可放在业务模块的 `framework/ai` 包下，使用 `@Component` 注册为 Spring Bean。应用启动时，`AgentCatalog` 按 `Spec.code` 补齐缺失的 `BUSINESS` 配置，保留管理员已设置的模型、提示词、预算和启停状态。[工作流模块 POM](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/pom.xml) · [AgentCatalog](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/kernel/AgentCatalog.java)

`Spec` 中的编码应全局唯一并在部署间保持稳定。`source` 标识服务端调用来源，`resourceType` 标识业务对象类型，两者由定义固定。`prompt` 提供首次安装的任务指导，最后三个参数依次是决策轮数、每轮工具数和总时限（秒）的上限。流程进度摘要的声明如下。

```java
private static final Spec SPEC = new Spec(
        "workflow-instance-progress", "流程实例进度摘要", "workflow.instance.progress",
        "workflow-instance", "用一句话概括当前流程进度。", List.of(), 1, 1, 15);
```

### 2.2 构造输入并验收输出

1. **定义 DTO。** `I` 表示已经授权的输入，`R` 表示可对业务接口公开的类型化结果。流程进度摘要的 `Facts` 只包含实际阶段和当前节点，`Summary` 在 record 构造器中校验阶段必填、摘要非空且不超过 100 字符。`resultType()` 返回 `Summary.class`，运行时据此生成 JSON Schema 并解析模型答案。
2. **准备本轮输入。** `prepare` 将所需字段组装成 `Input`，同时返回本次授权的工具。纯生成场景用 `List.of()`，可通过 `jsonObjectOutput` 请求模型原生 JSON 输出。把随代码发布的规则放在 `requiredInstructions()` 或 `Input.phase` 中，阶段还可设定超时及输出 token 上限。任务指导和业务输入分别来自管理配置与本轮授权数据。需要在[能力预览](../modules/ai-module.md#214-agent-能力配置)展示阶段时，覆写 `phases()` 并复用 `prepare` 的静态 `Phase` 定义，使用唯一的阶段编码。不要在此方法访问资源、执行工具或填入业务数据。未声明时只显示 Agent 级预算。
3. **核验业务结论。** `verifyResult` 在结构校验后执行。流程进度摘要比较结果与真实阶段。依据工具证据生成的结论还要核对引用和规则。验收函数保持只读，返回的历史摘要和拒绝说明只含可公开内容。[WorkflowProgressAgent](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/framework/ai/WorkflowProgressAgent.java) · [AgentDefinition](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/AgentDefinition.java)

```java
@Override
public Input prepare(Facts facts, ToolExecutionContext scope) {
    return new Input("当前阶段：" + facts.stage() + "\n当前节点：" + Objects.toString(facts.currentNode(), "未知"),
            List.of(), true, SUMMARY);
}

@Override
public Completion verifyResult(Facts facts, Summary reply, List<ToolObservation> observations) {
    return facts.stage() == reply.stage()
            ? Completion.accept(null)
            : Completion.reject("模型判断与流程实际状态不符");
}
```

### 2.3 从业务接口调用

入口使用业务权限码，回调按当前身份和租户复核目标资源后再加载输入。`runOn` 从服务端上下文绑定用户和租户，业务代码负责资源归属、角色和状态限制。流程实例接口要求 `workflow:instance:query`，`load(id)` 还要求工作流管理员或平台管理员，并在当前租户加载实例。模型调用应位于写事务之外。[WfProcessInstanceController](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/controller/admin/WfProcessInstanceController.java) · [后端开发规范](./backend-development-specification.md)

```java
return Result.success(runtime.runOn(progressAgent, id, () -> progressAgent.load(id)).view());
```

HTTP 响应使用 `AgentOutcome.view()` 返回运行 ID、状态、已验收的值和安全失败信息。`INVALID_OUTPUT` 表示结构或业务验收失败，`FAILED` 表示执行失败。需要规则降级时，业务代码可在进程内复用 `observations()` 中已取得的证据。[AgentOutcome](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/AgentOutcome.java)

### 2.4 配置模型并试跑

1. 启动已应用 AI 数据库迁移的后端。在「AI 管理 → Agent 管理」中按 `agentCode` 找到新配置，检查启用状态。多租户部署由具备 `ai:agent:config` 的平台管理员编辑全局配置。
2. 在「模型管理」启用可用的文本模型，再在 Agent 配置中选择决策模型或跟随默认文本模型。按需修改任务指导和预算。运行时按代码声明、管理配置和阶段限制收紧预算。[模型配置指南](../modules/ai-module.md#7-模型配置指南)
3. 调用业务入口。流程进度摘要可在流程实例详情生成，也可调用 `POST /admin-api/workflow/instance/{id}/progress-summary`。通过 `runId` 到「运行历史」查看终态、步骤、阶段和失败分类。`BUSINESS` 配置的运行入口是所属业务接口。

## 3. 按需扩展业务 Agent

### 3.1 增加只读取证工具

业务 Tool 使用 `TypedReadTool<P, V>`，其中 `P` 是模型参数，`V` 是业务验收使用的证据类型。定义包含工具编码、目录标题、所属模块和用途说明。编码在工具目录内保持唯一，同一个定义可由多个 Agent 复用。编码长度为 1 至 64，只能使用英文字母、数字、下划线和连字符。用途说明要写明模型何时调用以及会取得什么数据。[AgentToolDefinition](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/AgentToolDefinition.java)

1. **声明参数。** 使用 record 生成模型和工具目录共用的参数 Schema，使用构造器校验取值范围。无参工具使用 `TypedReadTool.NoArguments`，模型传 `{}`。有参工具在 `TypedReadTool` 构造器传入参数类型，例如 `PageArgument.class`，在 `bindOnce` 的查询函数中读取 `args.size()`。测试中的 `{"size": 2}` 有效，缺少 `size`、小数、越界值和额外字段会在查询前拒绝。[参数校验示例](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/test/java/com/forge/modules/ai/agent/kernel/AgentBusinessRuntimeTest.java)
2. **声明能力并按次绑定。** 把 `definition()` 加入 `Spec.tools`。`prepare` 根据本次任务实际需要，用 `bindOnce(scope, query)` 绑定工具并放入 `Input.tools`。查询依赖业务入口授权的资源，模型参数只控制资源范围内的筛选。每个绑定最多执行一次查询，非法参数在进入查询前拒绝，不消耗这一次额度。[TypedReadTool](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/TypedReadTool.java)
3. **返回并验收证据。** `Output<V>` 的 `modelData` 只含模型需要的字段，`evidence` 供 `verifyResult` 通过 `tool.evidence(observation)` 取回，`summary` 是运行历史可展示的非空摘要。把模型引用的编号和结论与本次真实证据核对。[WorkflowDiagnosisAgentAdapter](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/framework/ai/WorkflowDiagnosisAgentAdapter.java)

下面取流程终态诊断中的单个工具作为示例。`EvidenceAccess` 封装业务入口为当前流程实例授权的查询。在 `Spec.tools` 传入 `List.of(TERMINAL_DELIVERIES.definition())`，再按次绑定。

```java
private static final TypedReadTool<NoArguments, Evidence> TERMINAL_DELIVERIES = new TypedReadTool<>(
        Tool.TERMINAL_DELIVERIES.name(), "终态投递记录", "workflow",
        "查询当前实例的终态投递、状态和证据编号", NoArguments.class, Evidence.class);

@Override
public Input prepare(EvidenceAccess access, ToolExecutionContext scope) {
    var tool = TERMINAL_DELIVERIES.bindOnce(scope, args -> {
        Evidence evidence = access.read().apply(Tool.TERMINAL_DELIVERIES);
        return new TypedReadTool.Output<>(evidence.modelData(), evidence, evidence.summary());
    });
    return new Input("核对当前实例的终态投递。", List.of(tool));
}
```

需要限制单次查询结果数量时，可用下面的 record 声明参数。

```java
/** 单次查询的记录数，取值为 1 至 5。 */
private record PageArgument(int size) {
    private PageArgument {
        if (size < 1 || size > 5) {
            throw new IllegalArgumentException("只允许查询 1 至 5 项");
        }
    }
}
```

### 3.2 增加审批后的业务写入

1. 实现 `ApprovedAgent<I, R, C>`。模型输出建议 `R`，`propose` 使用已验收的结果复核当前资源，生成待审批的 `Proposal<C>`。命令 `C` 冻结必要字段与资源版本，`commandVersion()` 标识命令格式，候选人由业务代码确定。无需变更时返回 `Optional.empty()`。
2. `WAITING_APPROVAL` 表示提议已生成。候选人从「我的 Agent 待办」办理，批准后底座按租户领取命令。`execute` 根据 `scope`、命令和审批人复核当前业务权限及资源版本，在本地事务中执行并验证写入，返回安全的完成摘要。
3. 按稳定的 `operationId` 处理重复投递。远程副作用通过事务消息投递，并由接收端按 `operationId` 去重。覆盖审批驳回、权限撤销、草稿版本变化、重复办理和执行回滚。[ContractTitleAgent](../../apps/forge-server/forge-module-contract/forge-module-contract-biz/src/main/java/com/forge/modules/contract/framework/ai/ContractTitleAgent.java) · [业务审批执行机制](../modules/ai-module.md#27-接入业务-agent)

### 3.3 增加可重试的后台长任务

1. 注册 `AgentTaskDefinition<I, C, R>` Bean，声明稳定任务编码以及可序列化的输入、检查点和结果类型。用 `permissions(scope)` 和 `authorize(scope)` 声明范围权限。提交入口先校验目标资源，再用 `AgentTaskRuntime.submit` 提交冻结后的 `Submission`，包含范围、对象键、标题和预计工作项数。
2. 固定工作项的顺序，按项执行时复用 `SequentialAgentTask.run`。自定义阶段在外部调用前用 `Context.progress` 标记开始，验收通过后再用 `Context.save` 保存检查点。后台以发起人的当前权限执行，每次取用目标资源时继续做业务校验。
3. 为外部调用设置超时并响应中断。变更快照结构时，使用 `checkpointVersion()` 和 `restoreCheckpoint(...)` 处理存量检查点。管理端复用 `AgentTaskList.vue` 查看进度、读取结果和重试。验收时覆盖重复提交、权限撤销和从最近检查点恢复。[AgentTaskDefinition](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/task/AgentTaskDefinition.java) · [长任务恢复机制](../modules/ai-module.md#28-接入后台长任务)

### 3.4 接入评测中心

业务 Agent 默认不参加对照评测。参照 [WorkflowBacklogAgent](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/framework/ai/WorkflowBacklogAgent.java) 实现 `AgentDefinition.evaluationScenario()`，返回一个静态的 [EvaluationScenario](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/EvaluationScenario.java)。声明只包含业务场景和公开合成数据，不读取租户对象，不调用模型或工具。

- 给出稳定的场景编码、名称、排序、建议的评测集名称及 1 至 20 条样本。编码以大写字母开头，只含大写字母、数字和下划线，最多 24 个字符。已有编码关系到存量版本及报告，不能随展示文案改变。多个 Agent 共享场景时须使用相同的声明。
- 样本必须提供题名、问题、模拟材料、必含和禁止短语。公开示例不允许携带 `sourceRunId`。只有事实类需要填写 `evidence` 和 `action`，其余用五参数的 `Sample` 构造器。保存时同时校验场景、策略和来源授权。
- 选择 `EvaluationScenario.Strategy`。默认 `FACT` 按 `summary/evidence/next` 判分。进度摘要 `SUMMARY` 核对 `stage/text`，标题 `TITLE` 只核对 `title`，模板 `TEMPLATE` 检查 `name/sections/fields` 和变量引用，技能 `SKILL` 检查 `code/name/description/instructions`。协议和评分见[评测中心](../modules/ai-module.md#224-评测中心)。
- 新增协议时同步补齐服务端 `EvaluationFormats`、`EvaluationRules`、前端填写提示和报告字段对比。改变判分行为时调整 `EvaluationRules.version`，保持旧版指纹拒绝静默换规则。测试覆盖合规回答、业务错误、异常 JSON、跨租户访问和双侧复测。
- 部署并启用业务 Agent 后，`GET /ai/evaluation/scenarios` 自动返回相应模板，复用已有协议时无需注册数据字典或增加前端场景分支。目录查询不运行 `prepare`。检查停用后新建和运行不可选，已有版本和报告仍能查询。

### 3.5 注册 BOT 岗位模板

一个内置模板对应一个只读业务 Agent。开发者在业务模块注册 Spring Bean，负责人在「BOT 巡检」用模板创建自己的岗位。[BotTemplateRegistry](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/bot/BotTemplateRegistry.java) 从业务 Agent 目录发现模板并绑定执行器，[BotWorker](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/bot/BotWorker.java) 统一关联尝试、启动模型、核验结果和写回草稿。

| 数据来源 | 实现接口 | 参考实现 |
| --- | --- | --- |
| 负责人有权查询的业务数据 | [`LocalBotTemplate<R>`](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/LocalBotTemplate.java) | [WorkflowBacklogAgent](../../apps/forge-server/forge-module-workflow/forge-module-workflow-biz/src/main/java/com/forge/modules/workflow/framework/ai/WorkflowBacklogAgent.java) |
| 服务身份授权的 MCP 列表 | [`McpBotTemplate<R>`](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/McpBotTemplate.java) | [GitHubProjectAgent](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/bot/GitHubProjectAgent.java) |

1. **声明岗位。** 两个接口都继承 [`BotTemplate<I, R>`](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/api/agent/BotTemplate.java)。给 `spec()` 设置唯一且稳定的编码、来源和 `bot-execution` 资源类型。同一个编码不能改作其他数据来源。普通业务 Agent 不会自动成为岗位。直接实现基础接口、复用审批写入定义或声明不匹配的工具会在启动时被拒绝。
2. **限定查询范围。** 本地模板的 `sourceTool()` 返回一个低风险只读来源，`spec().tools()` 声明一个业务只读工具。在 `prepare` 中用 `bindOnce` 绑定 `access.read().get()`，保留平台提供的权限复核回调。MCP 模板通过 `sourceName()`、`supportedTools()` 声明来源和可接受的工具集合，模型工具列表必须为空。当前网关只支持公开仓库的 `list_issues`、`list_pull_requests`、`list_commits`。身份的全部授权都要符合模板范围。新增外部协议还需适配网关和证据解析。
3. **核验证据。** 定义 `resultType()`、`prepare`、`verifyResult` 和 `draft(input, outcome)`。本地模板从工具观察中取证。MCP 模板从本次 `Inspection.snapshot()` 取证，区分原调度窗口和实际采样时间。模型只接收最小投影，业务标题、仓库名等展示信息在本地拼入纯文本。模板不自行调度、计费或投递。
4. **按需开放入口。** `application()` 声明应用卡片与所需权限，编码自动映射到 `template:<code>`。应用中心复核启用状态和权限，岗位页从 `/ai/bot/templates` 再次核对预选项。复用现有策略时无需增加前端路由或模板编码判断。
5. **按需开放汇报。** 本地模板默认仅本人可见。需要审批投递时，覆盖 `report()` 返回业务权限和显示名。没有数值升级时让 `metricLabel` 为 `null`。提供指标时，用 `reportMetric` 读取已核验的数据。可通过 `delivered` 调整冻结草稿的固定标题。审批、投递和收件均复核权限。当前 MCP 模板仅支持本人查阅。
6. **按需提供租户草稿来源。** 通过 `draftProfile()` 提供公开的统计范围、列表选项和分析示例，默认返回空值，不影响原有建岗。排名来源设置正数 `maxRank` 且列表为空，列表来源设置 `maxRank=0` 且选项须在 `supportedTools()` 内。不要在能力声明里查询业务表、服务凭据或样本。[草稿服务](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/bot/BotTemplateDraftService.java) 会在当前请求中重新核对租户、来源和业务权限。草稿编号不进入 `AgentCatalog` 或 `BotTemplateRegistry`。需要新参数类型时，先增加对应的受控输入和业务校验，再开放页面选项。

验证时可参照 [BotTemplateRegistryTest](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/test/java/com/forge/modules/ai/agent/bot/BotTemplateRegistryTest.java) 和 [BotReportIntegrationTest](../../apps/forge-server/forge-server/src/test/java/com/forge/integration/BotReportIntegrationTest.java)。后者只在测试目录追加一个模板，覆盖岗位创建、试跑、审批、投递和撤权后收件箱计数。上线前还要核对无权、无证据、取消、额度不足、模板下线和原有岗位回归。

## 4. 新增通用对话 Agent 或编排图

### 4.1 配置对话 Agent 和编排图

只需调整任务指导、文本模型、内置技能或步数时，优先使用[创建向导](../modules/ai-module.md#237-agent-创建向导与应用模板)。向导复用 `conversational-assistant` 图，试跑成功并确认后才插入全局配置。`creation_template` 由服务端写入，后续编辑、启停和技能改绑不得清空或覆盖。该来源使新旧租户在未设置白名单时均不能调用工具。

增加模板时在 [AgentCreationTemplates](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/service/AgentCreationTemplates.java) 注册稳定编码、公开指导、虚构样例、可取消的内置技能版本和建议工具权限。不要复制现有 Agent 配置、服务凭据、租户技能或个人文档。补充模板目录、模型不可用、试跑确认、跨租户隔离和首次授权测试。模板调整不改写已创建的配置。

需要预置固定编码或自定义编排图时，按以下步骤接入。

1. 提示词、模型绑定或步数不同的预置助手可复用 `conversational-assistant` 图。新增 `ai_agent_config` 种子记录，使用稳定的 `agent_code`、`execution_mode = 'LEGACY'` 和对应 `graph_key`。参照内置助手填写提示词、`{input}` 模板和节点模型绑定。同步提供存量库迁移和全新库初始化数据。[内置助手配置](../../sql/init-ai.sql) · [数据库迁移规范](./backend-development-specification.md#5-数据库迁移)
2. 节点或路由需要变化时，在 AI 模块的 `agent/graph` 下实现 `AgentGraphDefinition` 并注册为 Spring Bean。`graphKey()` 返回唯一键，`build(ctx)` 声明 `StateGraph<AgentGraphState>` 的起点、节点、路由和终点。新配置的 `graph_key` 与该键一致。节点通过 `AgentGraphContext` 获取当前身份、工具目录和剩余预算，按需发布步骤和正文事件。最终节点将正文写入 `AgentGraphState.FINAL_ANSWER`，供 `AgentGraphRunner` 保存。涉及人工确认时，验证通过和驳回的分支、服务重启后的恢复以及重复调用处理。[ConversationalAssistantGraph](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/graph/ConversationalAssistantGraph.java) · [审批恢复机制](../modules/ai-module.md#29-对话和团队工具审批恢复)
3. 部署后进入「AI 对话」，切到 Agent 模式并选择已启用的配置。团队和定时任务复用各自的管理入口。团队成员的配置提供角色提示词、模型和工具范围，执行流程由 `SupervisorTeamGraph` 调度。[AI 模块前端页面](../modules/ai-module.md#3-前端页面)

### 4.2 定义通用对话 Tool

1. **注册 Tool。** 实现 `AgentTool` 并使用 `@Component` 注册。`definition()` 返回 `Scope.CONVERSATION` 和 `Effect.READ` 的 `AgentToolDefinition`，`ToolRegistry` 在启动时自动收集。使用 `objectSchema` 声明属性与必填字段。文档检索工具将 `keyword` 设为必填，`limit` 可省略。[AgentTool](../../apps/forge-server/forge-module-ai/forge-module-ai-api/src/main/java/com/forge/modules/ai/agent/tools/AgentTool.java) · [ToolRegistry](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/tools/ToolRegistry.java)
2. **校验执行。** 实现接口要求的单参 `execute(args)`。需要资源权限的工具还要覆写 `execute(args, context)`，根据服务端绑定的身份和租户校验资源。显式 Schema 的通用工具接收原始参数 Map，执行方法负责检查必填、类型和范围，或应用有意设置的默认值。文档检索通过 `availableToCaller` 要求有效用户身份，`ToolRegistry.forAgent` 限定本轮 Agent 和租户，取证时重新按当前用户、角色和已绑定文档过滤。检查点保存引用，模型请求前核验来源并读取片段。需要部署开关时可覆写 `availableInConversation()`。[DocumentSearchTool](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/tools/DocumentSearchTool.java)
3. **配置可见范围。** 通用对话使用当前运行可用的工具目录。已固定租户白名单的 Agent 需显式选择新增工具。风险由工具定义计算，在[知识与工具](../modules/ai-module.md#215-知识与工具)核对。Agent 团队按成员选择「继承可用工具」「禁用所有工具」或「仅允许所选工具」。只读工具如需人工确认，在定义中设置 `requiresApproval = true`，内置对话和团队编排会在执行前暂停。业务数据变更沿用 [审批写入流程](#32-增加审批后的业务写入)。

```java
private static final AgentToolDefinition DEFINITION = new AgentToolDefinition(
        "document_search", "文档检索", "ai", AgentToolDefinition.Scope.CONVERSATION, Effect.READ, false,
        "按关键词检索本人已绑定的文档，核验引用后返回相关片段。",
        AgentToolDefinition.objectSchema(Map.of(
                "keyword", Map.of("type", "string", "description", "检索关键词"),
                "limit", Map.of("type", "integer", "minimum", 1, "maximum", 10, "default", 5)), "keyword"));

@Override
public AgentToolDefinition definition() { return DEFINITION; }

@Override
public boolean availableToCaller(ToolExecutionContext context) {
    return context != null && context.hasUser();
}

@Override
public Object execute(Map<String, Object> args) {
    throw new BusinessException(403, "文档检索需要已授权的 Agent 和个人知识库");
}
```

文档检索只接受运行目录提供的身份与文档集合。直接调用 `execute` 会被拒绝，`UNRESTRICTED` 表示无用户身份，也无法使用个人知识库。

部署后，在「AI 管理 → Agent 管理 → 工具目录」核对编码、参数 Schema 和审批要求。用已授权账号从实际入口触发查询，在「运行历史」检查工具调用和结果。通用工具还应测试无用户身份、越权数据和团队禁用工具的场景。

### 4.3 接入新的 MCP 服务

普通只读服务先按[在线服务授权流程](../modules/ai-module.md#229-通用-mcp-工具与-agent-集成)验证。通用适配器支持符合命名和参数限制的查询，保留每次强制审批。需要专用请求头、资源绑定、结果字段过滤或独立公开性核验时，参照 [GitHub 适配器](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/mcp/GitHubMcpAdapter.java) 实现专用规则。

1. 在 [McpAdapter](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/mcp/McpAdapter.java) 所在包实现无状态适配器，在 [McpAdapters](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/mcp/McpAdapters.java) 注册官方 HTTPS 主机。按完整主机名匹配。服务名称、远端声明、工具名和前端传值均不能决定适配器。选用稳定的 `id()`，供管理端识别。
2. 给出本地工具清单、允许的参数和结果字段。按工具名在 `form(name, schema)` 内调用 `McpArguments.compile` 收窄参数，不能跨工具共用一份字段和方法合集。`inject(tool, arguments)` 在注入授权资源前复核历史快照，参见 [GitHub 参数规则](../../apps/forge-server/forge-module-ai/forge-module-ai-biz/src/main/java/com/forge/modules/ai/agent/mcp/GitHubMcpInputs.java)。`guidance` 只写本地调用说明，`source` 可使用本地标题、绑定仓库和已校验的正整数编号，禁止拼接外部返回的地址或自由输入。保留通用权限、限流、超时、地址校验、脱敏和调用审计。新的专用工具名会从通用查询中排除，接入前检查与已有服务重名的情况。
3. 限定仓库的首次审批需要实现 `repositoryRead` 及仓库校验。开放免审批还需明确实现 `supportsPublicRead` 和 `verification`。由适配器构造只读核验地址、媒体类型以及公开性与稳定编号的识别规则。通用层默认发起匿名 GET，发送工具参数前和收到结果后复查。令牌复用须由适配器通过 `verificationHost()` 声明固定域名，并在 `Verification` 中指定同一接收域名。只有授权人明确同意才可使用对应服务令牌。禁止从登记地址或模型参数推断核验域名，禁止重定向和失败后切换身份。错误提示只显示核验域名和本地生成的安全信息。当前仓库契约要求稳定的正整数编号，无法满足时保留审批。
4. 如需多个只读预设、仓库表单、字段顺序和示例，在[管理端适配配置](../../apps/forge-web/src/views/ai/mcp/adapters.ts)按同一标识登记。预设只填公开信息。试查回填须核对同一服务和授权范围，禁止自动发起查询。服务地址可能对当前用户隐藏，使用服务列表返回的 `adapter`。旧接口没有该标识时才兼容历史表单。
5. 扩展 `McpToolCallTest` 和 `McpIntegrationTest`，覆盖相似域名、同名工具、旧快照、核验超时、身份变更、撤权和跨租户隔离。若核验接口与 MCP 地址不同，验证错误只显示实际核验域名。使用模拟服务测试异常响应。
6. 复用 [6E 调用追踪](../modules/ai-module.md#233-mcp-调用追踪与诊断)。阶段计时限定在本次同步请求内，只有业务 `tools/call` 的 HTTP 执行和响应计入尝试与应答。不要将握手、核验或发现记为工具查询。诊断只记录本地标志和标识，不持久化业务参数、地址、报文或原始异常。

## 5. 验证与自查

在仓库根目录运行已有 Agent 回归测试。常规用例使用测试模型替身。开发通用 Tool 时可在测试列表加入 `DocumentSearchToolTest,TeamToolPolicyTest`，涉及工具审批恢复时加入 `AgentApprovalRecoveryIntegrationTest`。

```bash
mvn -f apps/forge-server/pom.xml -pl forge-server -am -Dmaven.test.skip=false \
  -Dtest=AgentBusinessRuntimeTest,BusinessAgentIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

- [ ] 登录用户通过实际页面或接口触发运行，结果、运行 ID 和运行历史中的终态一致。
- [ ] 无业务权限、资源归属不符或跨租户时，在模型调用前拒绝。工具执行和后台恢复遵守相同的资源范围。
- [ ] 超时、非法 JSON 和业务验收失败有明确状态。模型投影、对外响应和历史摘要仅包含各自所需的数据。
- [ ] 涉及审批或长任务时，覆盖权限变化、重试及保存后的恢复，核对业务状态和运行状态。
- [ ] 已补齐公共接口与关键逻辑注释，并按改动范围执行 `pnpm run check:backend` 和 `pnpm run check:frontend`。[后端开发规范](./backend-development-specification.md) · [前端开发规范](./frontend-development-specification.md)
