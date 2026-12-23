# 架构说明

forge-admin 的模块划分、分层约定与关键实现。整体结构图见 [README](../../README.md) 的「系统架构」。

## 目录结构

```text
forge-admin/
├── apps/
│   ├── forge-server/                    # 后端（多模块 Maven 项目）
│   │   ├── pom.xml                      # 根聚合 POM
│   │   ├── forge-dependencies/          # BOM 版本管理
│   │   ├── forge-framework/             # 框架层
│   │   │   ├── forge-common/            # 公共模块（注解、异常、响应、工具类）
│   │   │   ├── forge-spring-boot-starter-mybatis/   # MyBatis + 数据权限
│   │   │   ├── forge-spring-boot-starter-redis/     # Redis 配置
│   │   │   ├── forge-spring-boot-starter-security/  # JWT + OAuth2
│   │   │   ├── forge-spring-boot-starter-tenant/    # 多租户（SQL 自动注入 + 过滤器 + AOP）
│   │   │   ├── forge-spring-boot-starter-localcache/# 本地缓存
│   │   │   ├── forge-spring-boot-starter-plugin/    # 插件契约层（描述符/请求闸/License 验签）
│   │   │   └── forge-spring-boot-starter-web/       # Web + WebSocket
│   │   ├── forge-module-system/         # 系统模块
│   │   │   ├── forge-module-system-api/ # API 接口 + 实体 + DTO
│   │   │   └── forge-module-system-biz/ # 业务实现（含 auth、quartz）
│   │   ├── forge-module-workflow/       # 工作流模块
│   │   │   ├── forge-module-workflow-api/
│   │   │   └── forge-module-workflow-biz/
│   │   ├── forge-module-ai/             # AI 模块
│   │   │   ├── forge-module-ai-api/
│   │   │   └── forge-module-ai-biz/
│   │   ├── forge-module-screen/         # 大屏模块
│   │   │   ├── forge-module-screen-api/ # 实体 + DTO + 枚举
│   │   │   └── forge-module-screen-biz/ # Controller/Service/Mapper + safety/executor/cache/fault
│   │   ├── forge-module-demo/           # 业务示例插件（单模块结构，插件体系标准范例）
│   │   ├── forge-module-plugin/          # 插件管理模块（注册/启停/License/scope 门面）
│   │   ├── forge-module-contract/        # 合同模板模块（模板编辑/PDF 渲染/FlowLong 审批）
│   │   │   ├── forge-module-contract-api/ # 实体 + DTO + 纸张/方向/边距枚举
│   │   │   └── forge-module-contract-biz/ # Controller/Service/渲染层（HTML→PDF）+ 审批监听
│   │   └── forge-server/                # Spring Boot 启动入口
│   │
│   ├── forge-web/                       # 前端应用
│   │   ├── src/
│   │   │   ├── api/                     # API 接口定义
│   │   │   ├── components/              # 公共组件（含 components/hiprint 打印组件）
│   │   │   ├── composables/             # 组合式函数（useTableHeight、useTableSeq 等）
│   │   │   ├── layouts/                 # 布局组件（BasicLayout 分发器 + LayoutSidebar + LayoutTop）
│   │   │   ├── plugins/                 # vxe-table 全局配置
│   │   │   ├── router/                  # 路由配置（动态路由）
│   │   │   ├── stores/                  # Pinia 状态管理
│   │   │   ├── styles/                  # 样式文件
│   │   │   ├── themes/                  # 主题系统（套餐注册表 + 调色板 + 风格 + 运行时颜色派生）
│   │   │   ├── types/                   # TypeScript 类型定义
│   │   │   ├── utils/                   # 工具函数（含 utils/hiprint 打印工具）
│   │   │   └── views/                   # 页面组件（含 views/screen 大屏管理、views/system/print 打印模板）
│   │   │       ├── screen/              # 大屏管理页面
│   │   │       │   ├── index/           #   大屏列表
│   │   │       │   ├── editor/          #   编辑器入口（iframe 嵌入 goView）
│   │   │       │   ├── preview/         #   大屏预览
│   │   │       │   ├── render/          #   公开/登录大屏渲染
│   │   │       │   ├── data-source/     #   数据源管理
│   │   │       │   └── sql-whitelist/   #   SQL 白名单管理
│   │   │       ├── system/print/        # 打印模板管理（列表 + 表单 + design/ 设计器）
│   │   │       └── demo/hiprint/        # 打印调用示例页
│   │   └── package.json
│   │
│   ├── forge-screen/                    # 大屏编辑器（goView，独立 SPA）
│   │   ├── src/
│   │   │   ├── api/forge/               # 与 forge-admin 通信的 API
│   │   │   ├── store/                   # Pinia stores（chartEditStore，自动保存草稿）
│   │   │   ├── hooks/                   # useSync、useChartDataFetch
│   │   │   ├── packages/                # 图表组件库（Bars/Lines/Pies/Maps/...）
│   │   │   └── views/chart/             # 图表编辑视图
│   │   └── package.json
│   │
│   └── forge-miniapp/                   # 小程序应用
│       ├── src/
│       │   ├── api/                     # API 接口定义
│       │   ├── pages/                   # 页面组件
│       │   │   ├── login/               # 登录页
│       │   │   └── profile/             # 个人中心
│       │   ├── stores/                  # Pinia 状态管理
│       │   ├── static/                  # 静态资源（logo、头像）
│       │   └── composables/             # 组合式函数
│       └── package.json
│
├── docs-base/                           # 项目文档（开发规范、模块手册、使用指南）
├── scripts/                             # 模块脚手架、项目模板化与检查脚本
├── sql/                                 # 数据库脚本
├── tools/                               # 独立工具（license-cli 离线签发）
├── docker-compose.yml                   # Docker Compose 编排（Dockerfile 在各应用目录下）
└── .template/                           # 模板配置
```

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

## 技术栈

README 的「技术栈」只列主要技术，含版本号的明细如下。

### 后端

- Java 21
- Spring Boot 4.1.2（Spring Framework 7 / Security 7 / Tomcat 11）
- MyBatis Plus 3.5.18.1
- MySQL 8.0+
- Redis 6.0+
- JWT 认证（Redis 用户上下文缓存：命中路径零 DB 查询，权限变更即时失效）
- MyBatis Plus TenantLineInnerInterceptor（多租户）
- Spring Authorization Server 7（并入 Spring Security 7，OAuth2/OIDC）
- JustAuth（第三方登录）
- springdoc-openapi 3.2（Swagger UI）
- Jackson 3（tools.jackson，Long→字符串/时间戳序列化自定义）
- Quartz 定时任务
- FlowLong 1.2.7（国产工作流引擎）
- JSqlParser 4.9（SQL 解析与 AST 校验）
- jasypt-spring-boot-starter（配置文件加密）
- easy-trans（数据翻译框架，注解替代手动查询翻译字段）
- AES-256-GCM + BCrypt（数据加密与密码哈希）

### 前端

- Vue 3.4
- TypeScript 5.3
- Element Plus 2.4
- vxe-table 4.9（强大表格组件）
- vxe-pc-ui 4.6
- Pinia 2.1
- Vite 5.0
- vue-plugin-hiprint 0.0.58-fix（打印模板设计器）+ jQuery（hiprint 内部依赖，仅打印路由按需加载，不污染全局）+ lodash-es + min-dash

### 大屏编辑器

- goView 1.3.2（基于 VChart 的拖拽式大屏编辑器）
- VChart 2.0（图表渲染引擎）
- 通过 iframe 嵌入到 forge-web，组件编辑、自动保存草稿

### 移动端（小程序）

- uni-app + Vue 3
- 微信小程序授权登录
- Pinia 状态管理
- 独立的 app_user 用户表

### AI 能力（Java 原生）

- Spring AI 2.0.2（OpenAI 兼容协议直连上游，官方 OpenAI Java SDK + OkHttp 传输）
- LangGraph4j 1.9.2（Agent 编排：工具循环/审批中断/检查点恢复/多 Agent 团队协作）
- 多模型支持：DeepSeek、Qwen（通义）、GLM（智谱）、ERNIE（百度千帆 v2）
- 文档解析：Apache Tika（PDF、DOCX、TXT）
- SSE 流式响应（模型实例按 ai_model_config 表配置指纹缓存）
- 非流式调用主模型失败自动切换同类型备用模型（可配置开关）
