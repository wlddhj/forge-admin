<div align="center">

# forge-admin

**开箱即用的企业级后台管理系统 · Spring Boot 4 + Vue 3 + TypeScript**

RBAC 权限 · B2B SaaS 多租户 · 工作流审批 · 可视化大屏 · AI 对话与智能体 · 打印模板 · 等保二级

[![Stars](https://img.shields.io/github/stars/wlddhj/forge-admin.svg?style=flat&logo=github)](https://github.com/wlddhj/forge-admin/stargazers)
[![Forks](https://img.shields.io/github/forks/wlddhj/forge-admin.svg?style=flat&logo=github)](https://github.com/wlddhj/forge-admin/network)
[![Issues](https://img.shields.io/github/issues/wlddhj/forge-admin.svg?style=flat&logo=github)](https://github.com/wlddhj/forge-admin/issues)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](./LICENSE)
![JDK](https://img.shields.io/badge/JDK-21+-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-green)
![Vue](https://img.shields.io/badge/Vue-3.4-brightgreen)
![TypeScript](https://img.shields.io/badge/TypeScript-5.3-blue)
![MySQL](https://img.shields.io/badge/MySQL-8.0%2B-4479A1)
![Redis](https://img.shields.io/badge/Redis-6.0%2B-d63031)

**Github 镜像**：[github.com/wlddhj/forge-admin](https://github.com/wlddhj/forge-admin)

**Gitee 镜像**：[gitee.com/open-hj/forge-admin](https://gitee.com/open-hj/forge-admin)

**在线演示**：<http://8.153.14.1:82/>

</div>

## 核心亮点

| 能力 | 说明 |
|------|------|
| RBAC + 数据权限 | 用户/角色/菜单/部门/岗位五级管理，数据权限支持全部/本部门/本部门及以下/仅本人等多种范围 |
| B2B SaaS 多租户 | SQL 级自动隔离（TenantLineInnerInterceptor）、套餐化菜单分配、平台超管代管，配置开关一键回归单租户 |
| 工作流审批 | 基于 FlowLong 的可视化流程设计器，或签/会签/依次/票签多种办理方式，驳回策略/退回/撤回/加签/催办/拿回/唤醒等完整审批操作；AI 智能审批 + AI 智能路由；业务回调 SPI（签名 webhook）事件订阅外部系统；待办/超时/终态消息推送企业微信/钉钉工作通知；AI 辅助：智能填表 / 自然语言找流程 / 表单智能审核 / 流程异常排查 |
| 合同模板 | tiptap3 在线富文本编辑 + 变量芯片，所见即所渲染（编辑器与 PDF 双向统一基准）；纯 Java PDF 渲染（openhtmltopdf），纸张/方向/页边距档位全链路生效；FlowLong 审批集成，水印三态（审批中/定稿章/预览），定稿 PDF 自动归档附件；AI 起草（分章、后台任务）、AI 标题建议与合同评审 Agent |
| 可视化大屏 | goView 拖拽编辑器 + SQL/HTTP 双数据源 + AST 级 SQL 安全层（SELECT-only/表列白名单/强制 LIMIT/熔断/SSRF 防护） |
| AI 能力 | Spring AI 直连 DeepSeek/Qwen/GLM/ERNIE，SSE 流式对话（思考模型 reasoning 实时展示）、Tika 文档解析、智能摘要，模型配置表驱动；LangGraph4j Agent 编排：工具循环 + 高危审批中断 + 检查点恢复，Supervisor 多 Agent 团队协作与定时自动化；业务 Agent 平台：应用中心 / 任务中心 / 技能中心 / MCP 工具 / BOT 巡检 / 评测中心 / 成本治理 |
| 打印模板 | 基于 hiprint 的拖拽式模板设计器，浏览器原生打印预览，按编号跨租户调用 |
| 等保二级合规 | 密码策略/失败锁定/单点登录/AES-256-GCM 字段加密/XSS 过滤/审计脱敏（GB/T 22239-2019） |
| OAuth2 + 社交登录 | Spring Authorization Server 授权服务器，JustAuth 集成微信、钉钉扫码登录 |
| 10 套 UI 主题 | 预设套餐 + 调色板/布局/风格三维度独立切换 + 自定义主色 + 明暗双模式，无刷新切换 |
| 微信小程序 | 独立 `/app-api` 端点与 `app_user` 用户体系，微信授权登录一键注册 |
| 插件体系 | 编译期模块插件：描述符 SPI 声明菜单/数据权限，启动自动注册；离线 License（RSA2048 签名，租户+时间窗三要素）与页面在线签发双模式；租户级启停（菜单隐藏·接口拦截·数据保留）、平台总闸、每日到期巡检自动停用 |
| 工程化 | pnpm monorepo、业务模块脚手架（创建/删除）、项目模板化工具、Docker 容器化部署 |

## 系统架构

```mermaid
graph TB
    subgraph client["客户端"]
        direction LR
        Web["forge-web<br/>管理端 SPA<br/>Vue 3 + TS + Element Plus"]
        Mini["forge-miniapp<br/>微信小程序<br/>uni-app"]
        Screen["forge-screen<br/>goView 大屏编辑器<br/>iframe 嵌入管理端"]
    end

    subgraph gateway["接入层（双端点）"]
        direction LR
        AdminAPI["/admin-api · JWT + RBAC<br/>sys_user 用户体系"]
        AppAPI["/app-api · 微信授权登录<br/>app_user 独立用户体系"]
    end

    subgraph biz["业务模块（api + biz 分离）"]
        direction LR
        System["system<br/>RBAC · 多租户 · 定时任务"]
        Workflow["workflow<br/>FlowLong 审批流"]
        AI["ai<br/>Spring AI 多模型"]
        ScreenBiz["screen<br/>大屏 · SQL 安全层"]
        Demo["demo<br/>业务接入示例<br/>首个标准插件"]
        Plugin["plugin<br/>插件管理 · License"]
    end

    subgraph framework["框架层 forge-framework（7 Starter）"]
        direction LR
        FSecurity["security<br/>JWT · OAuth2 · JustAuth"]
        FPlugin["plugin<br/>插件契约 · License 验签"]
        FTenant["tenant<br/>SQL 级租户隔离"]
        FMybatis["mybatis<br/>数据权限 · 字段加密"]
        FWeb["web<br/>限流 · XSS · 审计日志"]
        FRedis["redis<br/>缓存 · 租户前缀"]
        FCommon["common<br/>注解 · 响应 · 工具"]
    end

    subgraph storage["存储与中间件"]
        direction LR
        MySQL[("MySQL 8<br/>业务数据")]
        Redis[("Redis 6<br/>缓存 · 限流 · 熔断")]
    end

    LLM["LLM 上游<br/>DeepSeek · Qwen · GLM · ERNIE"]

    Web --> AdminAPI
    Mini --> AppAPI
    Screen -.iframe 嵌入.- Web
    AdminAPI --> biz
    AppAPI --> biz
    biz --> MySQL
    System & ScreenBiz --> Redis
    AI --> LLM
    biz -.构建于.- framework

    classDef clientStyle fill:#E8F1FD,stroke:#4A90D9
    classDef gatewayStyle fill:#FFF3E0,stroke:#E8A23D
    classDef bizStyle fill:#E8F5E9,stroke:#66A36B
    classDef frameworkStyle fill:#F3E5F5,stroke:#9C6BB5
    classDef storageStyle fill:#FBE9E7,stroke:#D87566
    classDef externalStyle fill:#ECEFF1,stroke:#90A4AE
    class Web,Mini,Screen clientStyle
    class AdminAPI,AppAPI gatewayStyle
    class System,Workflow,AI,ScreenBiz,Demo,Plugin bizStyle
    class FSecurity,FPlugin,FTenant,FMybatis,FWeb,FRedis,FCommon frameworkStyle
    class MySQL,Redis storageStyle
    class LLM externalStyle
```

## 项目简介

forge-admin 是一款现代化的企业级后台管理解决方案，采用前后端分离架构：后端基于 Spring Boot 4 构建，多模块 Maven 结构 + MyBatis Plus + JWT 无状态认证；前端基于 Vue 3 + TypeScript + Element Plus + vxe-table，内置多套 UI 主题切换系统与品牌信息动态配置（Logo、项目名称、登录页文案），管理后台修改后全局生效，无需重新构建。支持 Docker 容器化部署，并提供项目模板化工具，可快速基于此项目创建新的管理系统。

## 项目截图



### 首页

![仪表盘](./docs-base/screenshots/dashboard.png)

### 用户管理

![用户管理](./docs-base/screenshots/user.png)

### 角色管理

![角色管理](./docs-base/screenshots/role.png)

### 菜单管理

![菜单管理](./docs-base/screenshots/menu.png)

### 流程模型

![流程模型](./docs-base/screenshots/model-setting.png)

### 定时任务

![定时任务](./docs-base/screenshots/job.png)


## 功能清单

各模块的详细说明与 API 端点见文末「相关文档」中的模块手册。

### 系统管理

| 功能 | 说明 |
|------|------|
| 用户管理 | 用户增删改查、密码重置、部门与岗位分配、权限诊断 |
| 角色管理 | 角色增删改查、菜单权限、数据权限 |
| 菜单管理 | 菜单增删改查、路由与权限配置、新窗口打开 |
| 部门管理 | 部门树、负责人账号、Excel 批量导入 |
| 岗位管理 | 岗位增删改查、所属部门、状态控制 |
| 字典管理 | 字典类型与数据、缓存刷新 |
| 参数配置 | 系统参数、按类型切换输入控件、业务 AI 开关状态 |
| 品牌设置 | Logo、项目名称、登录页文案，后台修改全局生效 |
| 文件配置 | 本地 / OSS 存储配置 |
| 通知公告 | 公告增删改查、发布管理 |
| 在线用户 | 在线用户查看、强制下线 |
| 租户管理 | 租户与套餐管理，平台超管可切换租户 |
| 插件管理 | 插件注册、租户级启停、License 导入与在线签发 |

### 监控中心

| 功能 | 说明 |
|------|------|
| 登录日志 | 登录记录查询、状态统计 |
| 操作日志 | 操作记录查询、审计追踪 |
| 定时任务 | 任务增删改查、执行控制、日志查看 |
| 服务监控 | 服务器状态、JVM 信息、Redis 监控 |

### 流程管理

| 功能 | 说明 |
|------|------|
| 模型管理 | 可视化流程设计器、模型部署、版本管理 |
| 审批流程 | 已部署流程查看、启停、版本切换 |
| 表单管理 | 可视化表单设计与配置 |
| 流程分类 | 树形分类管理 |
| 表达式管理 | 流程表达式增删改查 |
| 流程实例 | 实例查询、详情、取消、催办、唤醒 |
| 待办 / 已办 / 抄送 | 审批操作（通过、驳回、转办、加签等）、拿回、抄送记录 |
| AI 智能审批 / 路由 | 审批节点 AI 决策、条件分支 AI 路由，失败自动降级 |
| AI 智能填表 | AI 从申请材料提取表单建议，申请人确认后回填 |
| 自然语言找流程 | 用自然语言描述需求，推荐可发起的流程 |
| 表单智能审核 | AI 摘要、追问和审批意见建议，审批人逐条采用 |
| 流程异常排查 | 按实例 AI 诊断流程异常，支持批量诊断 |
| 业务单据预览 | 审批时预览业务单据与附件，手机端全屏 |
| 业务回调 | 事件订阅外部系统（签名 webhook） |
| IM 消息推送 | 待办、超时、终态通知推送企业微信、钉钉 |

### 合同管理

| 功能 | 说明 |
|------|------|
| 合同模板 | 在线富文本编辑、变量芯片、版本管理与模板检查、AI 起草与分章起草 |
| 合同分类 | 树形分类管理 |
| 合同列表 | 按模板起草、审批集成、PDF 预览与水印、定稿归档 |
| AI 标题建议 | 结合业务主题生成标题，草稿标题经审批 |
| 合同评审 | AI 合同评审，评审报告全屏展示、PDF 下载 |

### AI 功能

| 功能 | 说明 |
|------|------|
| 多模型对话 | DeepSeek、Qwen、GLM、ERNIE 等，流式输出、思考过程展示、自动生成标题 |
| AI 文档管理 | 文档上传、解析、智能摘要、问答 |
| Agent 编排 | 工具决策循环、审批中断与恢复、后台任务、个人知识库 |
| Agent 团队协作 | 多 Agent 分工、按依赖并行执行、结论汇总 |
| Agent 定时任务 | cron 驱动的后台自动化 |
| 应用中心 | 按权限浏览、收藏和最近使用的 AI 应用，Agent 创建向导 |
| 任务中心 | 任务进度、执行记录和待办，实时进度与重试 |
| 技能中心 | 平台技能与租户私有技能的试跑、发布、撤回与版本绑定 |
| 评测中心 | 版本对照、人工复核、租户试点与正式发布 |
| MCP 工具 | MCP 服务登记、工具发现、只读授权、审批调用与调用追踪 |
| BOT 巡检 | 定时巡检流程积压或 GitHub 项目并生成汇报；自动化中心统一管理巡检与定时任务 |
| 个人助手与长期记忆 | 默认对话目标与个性化设置；个人偏好与租户事实的记忆管理 |
| 成本治理 | 模型调用账单、月预算；业务 AI 入口统一开关 |
| 用量统计 | 调用用量看板，按日期与模型过滤 |

### 大屏管理

| 功能 | 说明 |
|------|------|
| 大屏列表 | 大屏增删改查、发布、复制、版本管理 |
| 大屏编辑器 | goView 拖拽式编辑器，多种图表 |
| 大屏渲染 | 公开或登录访问、主题切换、自动保存草稿 |
| 数据源管理 | SQL / HTTP 数据源，表列级白名单 |
| 大屏安全 | SQL 校验、列级白名单、SSRF 防护、熔断 |

### 打印管理

| 功能 | 说明 |
|------|------|
| 打印模板管理 | 模板增删改查、版本号、状态控制，按编号跨租户调用 |
| 模板设计器 | 基于 hiprint 的拖拽式设计器 |
| 打印预览 | 浏览器原生打印预览 |

### 移动端（小程序）

| 功能 | 说明 |
|------|------|
| 微信授权登录 | 一键授权、自动注册 |
| 个人中心 | 信息编辑、头像修改、手机绑定 |
| 账号注销 | 用户账号注销 |

### 系统工具

| 功能 | 说明 |
|------|------|
| 项目模板化 | 基于模板创建新项目 |
| 模块管理 | 创建 / 删除业务模块 |
| API 文档 | springdoc 在线文档（Swagger UI） |
| 业务示例插件 | `forge-module-demo`：项目立项接入审批流的完整示例 |

### 主题系统

| 功能 | 说明 |
|------|------|
| 预设套餐 | 10 套主题套餐，均支持明暗双模式 |
| 高级设置 | 调色板、布局、风格三维度独立切换，支持自定义主色 |
| 系统默认主题 | 后台配置默认主题，用户手动调整后固定为个人选择 |

## 特性

- **权限管理**：完整的 RBAC 权限系统，支持用户、角色、菜单、部门管理
- **数据权限**：支持部门数据权限隔离（5 种范围类型）
- **多租户**：B2B SaaS 多租户隔离（MyBatis Plus `TenantLineInnerInterceptor` + SQL 自动注入 + 缓存 key 前缀），可配置开关 `forge.tenant.enable`
- **OAuth2 授权服务器**：基于 Spring Authorization Server，支持授权码、客户端凭证等标准 OAuth2/OIDC 协议
- **第三方登录**：支持微信、钉钉扫码登录，基于 JustAuth 实现
- **工作流引擎**：集成 FlowLong 国产工作流引擎，支持流程设计、审批管理、待办任务、流程实例监控；或签/会签/依次/票签（权重+门槛）多种办理方式，驳回策略（终止/回发起人/上一节点/指定节点），催办/拿回/撤回/唤醒，发起紧急程度；AI 智能审批与 AI 智能路由；业务回调 SPI（签名 webhook 投递 + 重试 + 审计）；待办/超时/终态事件推送企业微信/钉钉工作通知（渠道凭据按租户配置）
- **可视化大屏**：基于 goView 的拖拽式大屏编辑器、多数据源配置、列级 SQL 白名单、SSRF 防护、数据源熔断
- **字典管理**：灵活的数据字典配置，支持缓存刷新
- **定时任务**：基于 Quartz 的定时任务管理和日志
- **文件存储**：支持本地存储，可扩展 OSS 等
- **AI 功能**：基于 Spring AI 原生实现（Java 直连上游模型），支持多模型对话、文档解析、智能摘要、思考过程实时流式展示、会话标题自动生成
- **API 文档**：springdoc-openapi 原生 Swagger UI
- **移动端支持**：独立的 `/app-api` 端点，支持微信小程序授权登录
- **强大表格**：vxe-table 提供列自定义、导出、打印等功能
- **打印模板**：基于 vue-plugin-hiprint 的拖拽式模板设计器，支持纸张/缩放/旋转、浏览器原生打印预览、按编号调用打印，模板跨租户共享
- **多套 UI 主题**：10 套预设套餐 + 7 色调色板/布局/风格三维度独立切换 + 自定义主色 + 明暗双模式 + 系统默认主题配置，CSS 变量两阶桥接（业务变量 → Element Plus/vxe-table）实现无刷新切换
- **等保二级合规**：符合 GB/T 22239-2019 二级等保要求的安全改造
  - **密码安全**：复杂度校验（8-32位、大小写+数字+特殊字符）、历史校验（5条不可重复）、90天有效期、首次登录强制改密、BCrypt 强度=12
  - **登录安全**：失败锁定（5次→15分钟）、图形验证码、单点登录（踢掉旧会话+refreshToken 同步失效）
  - **数据加密**：AES-256-GCM 敏感字段加密（phone/email）、jasypt 配置文件加密
  - **应用安全**：XSS 过滤器、安全响应头（CSP/HSTS/X-Frame-Options 等）、文件上传校验（扩展名+Magic Number）
  - **审计安全**：操作日志敏感字段自动脱敏（密码/手机号/邮箱/身份证）
- **大屏模块安全**：
  - **SQL 三道闸门**：AST 静态规则（SELECT-only / 禁 UNION/SET / 禁危险函数 / 禁系统表 / 必须 LIMIT）+ 表/列白名单（列级 fail-closed）+ 运行时 LIMIT/OFFSET 实参上限
  - **HTTP SSRF 防护**：`forge.security.screen.allowed-hosts` host 白名单、5s 连接/读取超时、1MB 响应体上限、可选强制 HTTPS
  - **数据源熔断器**：基于 Redis 滑动窗口，1 分钟内失败 10 次触发 30 秒熔断
  - **访问控制**：大屏支持公开访问（免登录）和登录访问，敏感 `config` 字段不在列表接口返回

## 技术栈

### 后端

- Java 21
- Spring Boot 4.1.2（Spring Framework 7 / Security 7 / Tomcat 11）
- Spring AI 2.0.2（LLM 对话/文档解析/摘要，官方 OpenAI Java SDK 传输）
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

## 快速开始

### 环境要求

- JDK 21+
- Node.js 18+（推荐 22.9.0）
- pnpm 9+（lockfile 为 9.0 格式，推荐 11.x）
- MySQL 8.0+
- Redis 6.0+
- 微信开发者工具（小程序开发）

### 安装

1. **克隆项目**

```bash
git clone <repository-url>
cd forge-admin
```

2. **创建数据库**

```bash
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS forge_admin DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
mysql -u root -p forge_admin < sql/init.sql
mysql -u root -p forge_admin < sql/init-ai.sql
mysql -u root -p forge_admin < sql/init-app.sql
mysql -u root -p forge_admin < sql/init-screen.sql
mysql -u root -p forge_admin < sql/init-workflow.sql
mysql -u root -p forge_admin < sql/init-demo.sql
mysql -u root -p forge_admin < sql/init-contract.sql
```

3. **启动后端**

```bash
cd apps/forge-server
mvn spring-boot:run -pl forge-server
```

后端服务运行在 http://localhost:8180

4. **启动前端**

```bash
cd apps/forge-web
pnpm install
pnpm dev
```

前端服务运行在 http://localhost:3000

5. **启动大屏编辑器**（可选）

```bash
cd apps/forge-screen
pnpm install
pnpm dev
```

大屏编辑器运行在 http://localhost:8001，通过 iframe 嵌入到 forge-web 的"大屏管理 → 编辑器"页面。

6. **启动小程序**（可选）

```bash
cd apps/forge-miniapp
pnpm install
pnpm dev:mp-weixin
```

小程序开发工具导入 `dist/dev/mp-weixin` 目录

7. **访问系统**

- 前端地址：http://localhost:3000
- 大屏编辑器：http://localhost:8001
- API 文档：http://localhost:8180/swagger-ui/index.html
- 默认账号：`admin` / `password`（启用多租户时登录页需输入租户标识，默认 `default`）
- OAuth2 使用文档：[docs-base/guide/oauth2-guide.md](docs-base/guide/oauth2-guide.md)

### 多租户（SaaS 模式，v2.1.0 起默认开启）

全库已租户化（2026-10-25 路径 A 治理，见 [docs-base/tenant-audit-20261025.md](docs-base/tenant-audit-20261025.md)），`forge.tenant.enable` 默认 `true`：

```bash
# 1. 存量库执行升级脚本（16 表补 tenant_id + 唯一键调整；全新建库跑最新 init*.sql 则跳过）
mysql -u root -p forge_admin < sql/upgrade-20261025-tenant-full.sql

# 2. 如需回归单租户模式，环境变量关闭并重启
TENANT_ENABLE=false
```

- 登录页输入租户标识（默认租户 `default`）；平台超管（admin）可通过顶栏租户切换器跨租户代管
- 已知限制与后续迭代见审计报告「六、治理落地记录」（OAuth2 授权记录归属默认租户、Agent 定时任务租户归属二期）

### 存量库增量升级

项目未引入 Flyway。全新建库执行 `sql/init*.sql` 已包含全部结构；已有数据库需手工执行增量脚本，脚本清单、执行顺序和注意事项见 [存量库增量升级指南](./docs-base/guide/upgrade-guide.md)。

## 开发命令

### 前端（在 `apps/forge-web` 目录下）

```bash
pnpm install    # 安装依赖
pnpm dev        # 启动开发服务器（端口 3000）
pnpm build      # 生产构建（含类型检查）
pnpm preview    # 预览生产构建
pnpm lint       # 运行 ESLint
pnpm test       # 运行 vitest 单元测试
```

### 大屏编辑器（在 `apps/forge-screen` 目录下）

```bash
pnpm install    # 安装依赖
pnpm dev        # 启动开发服务器（端口 8001）
pnpm build      # 生产构建
pnpm lint       # 运行 ESLint
```

### 小程序（在 `apps/forge-miniapp` 目录下）

```bash
pnpm install    # 安装依赖
pnpm dev:mp-weixin  # 微信小程序开发模式
pnpm build:mp-weixin # 微信小程序生产构建
```

通过 `VITE_TENANT_CODE` 配置小程序所属租户，默认使用 `default`。

### 后端（在 `apps/forge-server` 目录下）

```bash
mvn spring-boot:run -pl forge-server    # 启动开发服务器
mvn clean compile                       # 仅编译
mvn clean package -DskipTests           # 打包 JAR（跳过测试）
mvn test                                # 运行所有测试
mvn test -Dtest=ClassName -pl <module>  # 运行指定模块的单个测试类
```

## 目录结构

```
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
├── docker/                              # Docker 配置
├── scripts/                             # 项目初始化脚本
├── sql/                                 # 数据库脚本
└── .template/                           # 模板配置
```

## 架构要点

- **后端**：Maven 多模块，框架层与业务模块分离；业务模块按 `controller → service → mapper` 分层，api 与 biz 拆分；`/admin-api` 与 `/app-api` 双端点分别服务管理端和小程序
- **前端**：Vue 3 + TypeScript + Element Plus，列表统一用 vxe-table，路由由后端菜单树动态生成
- **AI**：全部在 Java 端实现（Spring AI + LangGraph4j），无独立 AI 服务进程；业务 Agent 在所属模块注册
- **大屏**：goView 编辑器以 iframe 嵌入，数据源经 SQL 安全校验与熔断
- **打印**：基于 hiprint 的拖拽式设计器，模板按编号跨租户调用
- **权限**：JWT + RBAC，接口用 `@PreAuthorize`，页面用 `v-permission`，数据范围由 SQL 过滤
- **横切能力**：操作日志、数据权限、限流、缓存以注解接入（`@OperationLog`、`@DataPermission`、`@RateLimiter`、`@Cacheable`）

详见[架构说明](./docs-base/guide/architecture.md)。

## 基于模板创建新项目

```bash
pnpm run init <项目名称> "<项目描述>" <包名>
# 示例：pnpm run init my-admin "我的管理系统" com.mycompany
```

自动扫描所有模块的 Java 源码目录，重命名包名、更新配置文件、前端标题和数据库名。生成的新项目默认端口与模板错开（后台 8081、前端 3001），可与本模板同时本地运行。详见 [docs-base/template-guide.md](docs-base/template-guide.md)。

新项目通过 [AGENTS.md](AGENTS.md) 和 [CLAUDE.md](CLAUDE.md) 提供前后端规范入口。在新项目根目录执行 `git init && pnpm install --frozen-lockfile` 安装依赖并注册推送检查。

## 模块管理

### 创建新模块

```bash
node scripts/create-module.js <模块名称> "<模块描述>"
# 示例：node scripts/create-module.js order "订单管理模块"
```

按项目的基础包名创建 api/biz 分层目录，并注册 Maven 模块和依赖。业务类和迁移 SQL 的编写步骤见 [新模块开发向导](docs-base/development/module-development.md)。

### 删除模块

```bash
./scripts/remove-module.sh <模块名称>
# 示例：./scripts/remove-module.sh workflow
```

自动从 pom.xml 移除模块引用、删除依赖关系、清理迁移脚本和模块目录。

## Docker 部署

### 全新安装

```bash
cp .env.example .env       # 填写必填密钥（MySQL/Redis/JWT/AES，参考文件内注释）
docker compose up -d
```

MySQL（utf8mb4）、Redis、backend、frontend 四服务编排，健康检查依赖链自动拉起。**MySQL 首次启动时自动按序执行 `sql/` 下的七份初始化脚本**（含项目立项和合同）。MySQL 的宿主端口绑定到 `127.0.0.1`。前端镜像包含管理端和 `/screen-app/` 下的大屏应用。增量迁移脚本位于 `apps/forge-server/**/db/migration/`（项目未引入 Flyway，需按版本号手工执行）。

访问：http://localhost（前端）、http://localhost/swagger-ui/index.html（API 文档，生产可按等保要求在 nginx.conf 移除该代理）

### 升级

```bash
# 1. 备份数据库（数据卷不会被重建，备份仅为升级兜底）
docker exec forge-admin-mysql sh -c 'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --databases $MYSQL_DATABASE' > backup-$(date +%Y%m%d%H%M).sql

# 2. 拉取最新代码并重建镜像（backend 的 POM 分层缓存使增量构建较快）
git pull
docker compose build

# 3. 重建容器（mysql-data/redis-data 数据卷自动保留，初始化脚本不会重复执行）
docker compose up -d

# 4. 执行本次新增的增量迁移（项目未引入 Flyway，需按版本号顺序手工执行）
#    对比升级前后的 db/migration/ 目录，逐个执行新出现的脚本：
mysql -h 127.0.0.1 -P ${MYSQL_EXPOSE_PORT:-3306} -u root -p forge_admin \
  < apps/forge-server/forge-server/src/main/resources/db/migration/V2026xxxx__xxx.sql
```

说明：

- 升级只会重建前后端容器；`docker compose down` 不带 `-v` 不会删除数据卷，**切勿在升级场景使用 `down -v`**（会清空数据库）
- `.env` 中已配置的密钥与端口在升级后保持生效，新增配置项以 `.env.example` 为准按需补充
- 此前已创建的 MySQL 数据卷不会自动执行新增的初始化脚本。若缺少合同或立项表，备份后按当前库的版本执行对应迁移。
- 增量脚本的清单与执行顺序见[存量库增量升级指南](./docs-base/guide/upgrade-guide.md)
- 后台旧版刷新令牌缺少用户和租户绑定。升级后若续期提示失效，重新登录一次即可。
- 私有附件通过登录后的下载接口访问。使用对象存储时，私有附件所在存储桶或对象须禁止匿名读取，历史公网直链的访问权限由对象存储策略管理。
- 升级后可用 `docker compose ps` 确认四服务健康，`docker logs -f forge-admin-backend` 观察启动日志

## 配置说明

后端配置、前端环境变量、安全、多租户等配置项见[配置说明](./docs-base/guide/configuration-guide.md)。

## 相关文档

### 流程模块(`docs-base/modules/workflow/`)

按阅读顺序排列,新接手流程模块从 `01` 开始:

| 文档 | 目标读者 | 用途 |
|------|----------|------|
| [01.workflow-usage.md](docs-base/modules/workflow/01.workflow-usage.md) | 流程管理员 / 配置人员 / 最终用户 | 流程管理菜单、完整配置流程、候选人策略、触发器任务、待办/已办、状态码 |
| [02.condition-node-guide.md](docs-base/modules/workflow/02.condition-node-guide.md) | 流程设计者 / 后端开发 | 条件节点(type=3 / type=4)实际行为、触发条件使用时机、SpEL 求值、兜底机制 |
| [03.trigger-bean-guide.md](docs-base/modules/workflow/03.trigger-bean-guide.md) | 后端开发 | 自定义 `@FlowLongTrigger` Bean、`AbstractFlowLongTrigger` 抽象基类、4 种业务模式、反射调用 |
| [04.ai-approval-and-routing.md](docs-base/modules/workflow/04.ai-approval-and-routing.md) | 流程设计者 / 流程管理员 / 后端开发 | AI 智能审批与 AI 智能路由：能力对比、设计器配置、降级链、审计表查询与 FAQ |
| [05.business-callback-guide.md](docs-base/modules/workflow/05.business-callback-guide.md) | 外部系统集成方 / 流程管理员 / 后端开发 | 业务回调（Webhook 事件订阅）：事件类型与引擎映射、HMAC-SHA256 签名验签、投递重试、载荷契约 |
| [06.business-integration-guide.md](docs-base/modules/workflow/06.business-integration-guide.md) | 业务后端开发 | 业务模块接入工作流对接步骤：形态选型、businessKey 与业务表设计、状态回写幂等 |
| [07.im-notify-guide.md](docs-base/modules/workflow/07.im-notify-guide.md) | 流程管理员 / 运维 / 后端开发 | 审批消息推送企业微信/钉钉：渠道配置、账号绑定、事件类型、故障排查 |

### 其他文档

| 文档 | 用途 |
|------|------|
| [docs-base/guide/oauth2-guide.md](docs-base/guide/oauth2-guide.md) | OAuth2 授权服务器使用(第三方应用接入本系统做用户认证) |
| [docs-base/template-guide.md](docs-base/template-guide.md) | 基于本项目创建新管理系统(项目模板化) |
| [docs-base/guide/deployment-guide.md](docs-base/guide/deployment-guide.md) | 服务部署(环境变量配置、Docker Compose、镜像构建与容器运行) |
| [docs-base/guide/upgrade-guide.md](docs-base/guide/upgrade-guide.md) | 存量库增量升级（升级脚本清单、执行顺序、注意事项） |
| [docs-base/guide/configuration-guide.md](docs-base/guide/configuration-guide.md) | 配置说明（后端配置、前端环境变量、安全、多租户、大屏与打印模板初始化） |
| [docs-base/guide/architecture.md](docs-base/guide/architecture.md) | 架构说明（后端多模块与依赖、大屏分层与安全、前端表格、动态路由、AI 与打印架构、权限控制） |
| [docs-base/guide/data-permission-guide.md](docs-base/guide/data-permission-guide.md) | 数据权限(部门级 / 本人级)使用说明 |
| [docs-base/guide/permission-governance.md](docs-base/guide/permission-governance.md) | 权限专项操作指南（升级与授权、排查授权、授权变更记录、历史管理员转换） |
| [docs-base/development/database-design-specification.md](docs-base/development/database-design-specification.md) | 数据库设计规范(字段命名、索引、关联关系) |
| [docs-base/development/module-development.md](docs-base/development/module-development.md) | 新建业务模块的开发向导(端到端流程) |
| [docs-base/development/agent-development-guide.md](docs-base/development/agent-development-guide.md) | Agent 开发指南（只读接入、取证工具、审批写入、后台任务和对话编排） |
| [docs-base/development/backend-development-specification.md](docs-base/development/backend-development-specification.md) | 后端开发规范(模块结构、分层模板、横切关注点) |
| [docs-base/development/frontend-development-specification.md](docs-base/development/frontend-development-specification.md) | 前端开发规范(API、页面模板、vxe-table、弹窗/抽屉) |
| [docs-base/development/field-translation-guide.md](docs-base/development/field-translation-guide.md) | 字段翻译与字典渲染（easy-trans 基础表翻译、DictLabelUtils 后端字典组装、前端 useDict 三链路分工） |
| [docs-base/guide/print-template-guide.md](docs-base/guide/print-template-guide.md) | 打印模板使用指南（hiprint 设计器/调用打印/多租户行为/常见问题） |
| [docs-base/modules/ai-module.md](docs-base/modules/ai-module.md) | AI 模块使用手册（多模型对话/文档解析、模型配置、Agent、应用/任务/技能中心、MCP、BOT、成本治理、API 端点） |
| [docs-base/modules/screen-module.md](docs-base/modules/screen-module.md) | 大屏模块使用手册（使用流程、API、SQL 白名单管理、安全护栏、故障排查） |
| [docs-base/modules/contract-module.md](docs-base/modules/contract-module.md) | 合同模板模块使用手册（模板编辑器/变量芯片、PDF 渲染与水印、审批集成、API 端点、数据库表） |
| [docs-base/guide/quartz-job-guide.md](docs-base/guide/quartz-job-guide.md) | 定时任务（Quartz）使用指南（JobHandler 接口约束、invoke_target 格式、开发与排查） |
| [docs-base/tenant-audit-20261025.md](docs-base/tenant-audit-20261025.md) | 全库租户化路径 A 治理审计报告（16 表改造记录、已知限制） |

## 许可证

MIT License
