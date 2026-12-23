# 架构说明

forge-admin 的模块划分、分层约定与关键实现。整体结构图见 [README](../../README.md) 的「系统架构」，目录树见「目录结构」。
## 后端多模块架构

后端采用 22 模块的 Maven 多项目结构，各模块职责清晰：

```
forge-dependencies        → BOM 版本管理
forge-framework (8模块)   → 框架层，可独立版本管理（含多租户/本地缓存/插件契约 starter）
forge-module-system (2)   → 系统模块，api/biz 分离
forge-module-workflow (2) → 工作流模块，api/biz 分离（基于 FlowLong）
forge-module-ai (2)       → AI 模块，api/biz 分离
forge-module-screen (2)   → 大屏模块，api/biz 分离（含 SQL 安全层）
forge-module-contract (2) → 合同模板模块，api/biz 分离（富文本模板 + PDF 渲染 + FlowLong 审批）
forge-module-demo (1)     → 业务示例模块，单模块结构（项目立项接入审批流）
forge-module-plugin (1)   → 插件管理模块，单模块结构（注册/启停/License/scope）
forge-server              → Spring Boot 启动入口
```

每个业务模块遵循分层结构：`controller/admin/` + `controller/app/` → `service/` → `mapper/`，实体和 DTO 放在 `api` 子模块供跨模块引用。

**双端点架构：**
- `/admin-api/**` — 后台管理端点，使用 `sys_user` 表 + `@PreAuthorize` 权限控制
- `/app-api/**` — 移动端端点，使用独立的 `app_user` 表 + 微信授权登录

框架通过 `WebMvcConfigurer.configurePathMatch()` 根据 Controller 包名（`controller.admin` / `controller.app`）自动注入路径前缀，Controller 代码无需手动指定前缀。

**模块依赖关系：**
- `forge-server` ← `system-biz`、`workflow-biz`、`ai-biz`、`screen-biz`、`contract-biz`、`demo`、`plugin`
- `workflow-biz` ← `workflow-api`、`system-api`、`starters`、`flowlong`
- `ai-biz` ← `ai-api`、`system-api`、`starters`、`spring-ai`（直连 LLM 上游）
- `system-biz` ← `system-api`、`starters`、`quartz`
- `screen-biz` ← `screen-api`、`system-api`、`starters`
- `contract-biz` ← `contract-api`、`system-api`、`system-biz`（附件）、`workflow-biz`（审批联动）

**横切关注点：**
- `@OperationLog` — 基于 AOP 的审计日志
- `@DataPermission` — SQL 级数据范围过滤
- `@RateLimiter` — 基于 Redis 令牌桶的限流
- `@Cacheable/@CacheEvict` — Redis 缓存

## 大屏模块分层

`forge-module-screen-biz` 是少数按子包组织的模块，关键子包：

- `safety/` — SQL 安全三道闸门：`SqlSafetyValidator`（AST 规则：SELECT-only、禁 UNION/SET、禁危险函数、必须 LIMIT）、`SqlSafetyGuard`（编排器）、`WhitelistService`（表/列级白名单校验，列级 fail-closed）
- `executor/` — 数据源执行器：`SqlDataSourceExecutor`（动态 SQL + 参数绑定 + @DataPermission）、`HttpDataSourceExecutor`（SSRF 防护：`ScreenProperties.allowedHosts`）
- `cache/` — Redis 缓存（key = `dataSourceId + paramsJson`）
- `fault/` — 熔断器：基于 Redis 滑动窗口统计失败次数，达阈值拒绝请求

数据源表 `sys_screen_data_source.config` 含 SQL 原文/HTTP URL 等敏感信息。列表接口通过 `qw.select()` 排除 `config` 字段（详见 `SysScreenDataSourceServiceImpl.page`），详情接口正常返回以支持编辑回显。

**大屏安全 API：**
- `POST /admin-api/screen/data-source/{id}/execute` — 执行数据源（内部走 SQL 三道闸门 + 熔断器）
- `GET /admin-api/screen/code/{code}` — 按 code 加载大屏（运行时使用，`permitAll`，支持公开大屏）
- `PUT /admin-api/screen/publish/{code}` — 发布大屏（草稿覆盖到正式 config）

## 前端表格组件（vxe-table）

所有列表页面统一使用 vxe-table，提供：
- 列自定义（显示/隐藏、排序、固定）
- 数据导出（CSV、HTML、XML、TXT）
- 打印功能
- 虚拟滚动（大数据量优化）
- 树形表格（菜单、部门）

**表格命名约定：** `sys{Module}Table`（如 `sysUserTable`、`sysRoleTable`）

## 大屏编辑器集成

goView 编辑器是独立的前端 SPA（`apps/forge-screen`），通过 iframe 嵌入到 `apps/forge-web/src/views/screen/editor/` 和 `preview/`：

- 编辑：用户在 goView 中拖拽组件、绑定 forge 数据源 → 自动保存草稿到后端 `config_draft`
- 渲染：访问 `/screen/render/{code}` → 加载正式 `config` → 渲染图表
- 数据源绑定：编辑器内 `executeDataSource(id, params)` 走 SQL 三道闸门 + 熔断器

## 动态路由

后端返回菜单树 → 转换为 Vue Router 配置 → 通过 `import.meta.glob` 解析组件 → `router.addRoute()` 添加路由。

## AI 能力架构

AI 能力全部在 Java 端实现（Spring AI 直连上游模型，无独立 AI 服务进程）：

- **LlmClient / SpringAiLlmClient** — LLM 门面：非流式对话 + SSE 流式（`{"content":"…"}` 增量帧 + `[DONE]` 结束帧）
- **OpenAiChatModelFactory** — 按 `ai_model_config` 表编程式构建/缓存模型实例（配置变更指纹失效重建）
- **TikaDocumentParser / DocumentSummarizer** — 文档解析（PDF/DOCX/TXT）与三风格摘要
- **ModelHealthProbe** — 模型可用性探测（max_tokens=1 探测，密钥无效自动置不可用）
- **Agent 编排（agent/）** — LangGraph4j 内核（图定义/注册表/执行器/MySQL 检查点）+ 两张内置图：单 Agent 对话图（图片理解→工具决策循环→高危审批中断→流式总结）与 `SupervisorTeamGraph` 团队协作图（主管调度分派 → 专家独立执行 → 汇报回填 → 流式汇总）；内置工具 `sql_query`（高危，SQL 安全层+租户改写）/`http_fetch`，团队成员可配白名单
- **业务 Agent** — 流程诊断、智能填表、合同起草/标题/评审等业务 Agent 复用同一运行底座（模型选择、运行记录、审批与后台任务），在所属业务模块注册定义，接入方式见 [Agent 开发指南](../development/agent-development-guide.md)

四家 provider（DeepSeek/Qwen/GLM/ERNIE）统一走 OpenAI 兼容协议，端点与密钥在「系统管理 → AI 模型配置」维护。

**API 端点：** `/admin-api/ai/chat/**`、`/admin-api/ai/document/**`、`/admin-api/ai/model/**`、`/admin-api/ai/agent/**`（编排/运行/待办/定时任务）、`/admin-api/ai/team/**`（Agent 团队）；应用中心、任务中心、技能、评测、MCP、BOT、成本治理等端点见 [AI 模块手册](../modules/ai-module.md)

## 打印模板架构

系统基于 `vue-plugin-hiprint` 实现拖拽式打印模板设计与浏览器原生打印：

- **后端**（`forge-module-system`）：`SysPrintTemplate` 实体 + DTO + Mapper + Service + Controller，提供 6 个 REST 端点（list/get/getByCode/create/update/delete）
- **前端**（`apps/forge-web`）：
  - `components/hiprint/` — 复用组件（`preview.vue` 预览弹窗、`print-view.vue` 调用打印）
  - `utils/hiprint/` — 工具（`template-helper.js` 模板工厂、`modal.js` 弹窗辅助）
  - `views/system/print/` — 列表页 + 表单弹窗 + `design/` 设计器
  - `views/demo/hiprint/` — 按编号调用打印的示例页
- **数据表 `sys_print_template`**：跨租户共享表（在 `ignore-tables` 白名单），`template_code` 全表唯一，`contents` 字段存 hiprint JSON
- **依赖**：`vue-plugin-hiprint@0.0.58-fix`、`jquery`（hiprint 内部依赖，仅打印路由按需 import，已退出全局启动路径，不再暴露 `window.$`）、`lodash-es`、`min-dash`

**关键流程：**
1. 列表 → 新增模板（填编号/名称）→ 路由跳转 `/system/print/design?id=N` 进入设计器
2. 设计器内拖拽元素、绑定字段、设置纸张/缩放 → 保存（`PUT /admin-api/system/print-template`，contents 携带 JSON）
3. 业务方调用：`GET /admin-api/system/print-template/code/{code}` 取模板 JSON → 用 `print-view.vue` 触发浏览器打印

## 权限控制

- **后端**：`@PreAuthorize("hasAuthority('system:user:list')")`
- **前端模板**：`v-permission="'system:user:add'"`
- **前端脚本**：`hasPermission('system:user:add')`
