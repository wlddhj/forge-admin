<div align="center">

# forge-admin

**开箱即用的企业级后台管理系统 · Spring Boot 4 + Vue 3 + TypeScript**

RBAC 权限 · B2B SaaS 多租户 · 工作流审批 · 可视化大屏 · AI 对话 · 打印模板 · 等保二级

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
| 工作流审批 | 基于 FlowLong 的可视化流程设计器，或签/会签/依次/票签多种办理方式，驳回策略/退回/撤回/加签/催办/拿回/唤醒等完整审批操作；AI 智能审批 + AI 智能路由；业务回调 SPI（签名 webhook）事件订阅外部系统；待办/超时/终态消息推送企业微信/钉钉工作通知 |
| 合同模板 | tiptap3 在线富文本编辑 + 变量芯片，所见即所渲染（编辑器与 PDF 双向统一基准）；纯 Java PDF 渲染（openhtmltopdf），纸张/方向/页边距档位全链路生效；FlowLong 审批集成，水印三态（审批中/定稿章/预览），定稿 PDF 自动归档附件 |
| 可视化大屏 | goView 拖拽编辑器 + SQL/HTTP 双数据源 + AST 级 SQL 安全层（SELECT-only/表列白名单/强制 LIMIT/熔断/SSRF 防护） |
| AI 能力 | Spring AI 直连 DeepSeek/Qwen/GLM/ERNIE，SSE 流式对话（思考模型 reasoning 实时展示）、Tika 文档解析、智能摘要，模型配置表驱动；LangGraph4j Agent 编排：工具循环 + 高危审批中断 + 检查点恢复，Supervisor 多 Agent 团队协作与定时自动化 |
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

### 系统管理

| 功能 | 说明 |
|------|------|
| 用户管理 | 用户增删改查、状态控制、密码重置、部门关联、岗位分配，左侧部门树过滤 |
| 角色管理 | 角色增删改查、菜单权限分配、数据权限设置 |
| 菜单管理 | 菜单增删改查、路由配置、权限标识、图标设置 |
| 部门管理 | 部门树形结构、增删改查、负责人设置 |
| 岗位管理 | 岗位增删改查、所属部门维护与筛选、状态控制 |
| 字典管理 | 字典类型和数据管理、缓存刷新 |
| 参数配置 | 系统参数增删改查、缓存刷新、分组筛选 |
| 品牌设置 | 项目 Logo（上传）、项目名称、登录页主/副标题运行时配置，登录页/侧边栏/顶栏/移动端菜单/标签页标题/favicon 全局生效，未配置时回退默认值 |
| 文件配置 | 文件存储配置（本地/OSS） |
| 通知公告 | 公告增删改查、发布状态管理 |
| 在线用户 | 查看在线用户、强制下线 |
| 租户管理 | 租户 CRUD（仅平台超管可见），创建时自动生成租户管理员账号 + 强密码 + 首次登录强制改密 |
| 套餐管理 | 租户套餐（菜单包）维护，差异化菜单分配已在运行时生效（菜单树与权限码双路过滤，平台超管不受限） |
| 租户切换 | 平台超管通过 `X-Tenant-Id` 切换操作租户上下文，前端头部下拉切换 |
| 插件管理 | 插件注册列表（版本/提供方）、租户级启停（License 硬闸，停用菜单隐藏数据保留）、平台总闸；License 导入/在线签发（双模式）/撤销/到期巡检自动停用；插件数据权限 scope 勾选式授予（[插件模块手册](./docs-base/modules/plugin-module.md) · [插件开发指南](./docs-base/modules/plugin-development-guide.md)） |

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
| 模型管理 | 流程模型设计（钉钉式可视化设计器：审批/抄送/条件/触发器/并行/包容/子流程/定时器/路由分支节点）、模型部署、版本管理，左侧分类树过滤；流程标题规则（`${}` 变量模板：流程名/发起人/业务键/日期/表单变量组合，实例列表展示动态标题） |
| 审批流程 | 已部署流程查看、启用/停用、版本切换，左侧分类树过滤 |
| 表单管理 | 表单设计（可视化拖拽）、表单配置 |
| 流程分类 | 分类树形结构（层级码编码、防环校验、前缀命中子树筛选）、增删改查 |
| 流程实例 | 实例查询、详情查看（流转轨迹/审批时间线/AI 决策记录）、取消流程、催办、唤醒（终态实例重新激活）、紧急程度标识 |
| 待办任务 | 待办列表（我的待办/抢办池）、审批操作（通过/驳回/委派/转办/退回/撤回/加签/减签/认领/催办） |
| 已办任务 | 已办列表、审批记录查看、拿回（流程仍在审批中时可取回） |
| 抄送列表 | 抄送记录查看，终态自动抄送策略 |
| 表达式管理 | 流程表达式增删改查 |
| AI 智能审批 | 审批节点 AI 决策（通过/驳回/转人工），事务提交后异步执行，置信度阈值 + 失败降级策略，决策审计落库 |
| AI 智能路由 | 条件/包容/路由网关 AI 分支决策（同步限时 30s），降级链 SpEL 条件 → 默认分支，路由审计落库 |
| 业务回调 | 事件订阅外部系统（taskCreated/taskCompleted/instanceFinished），HMAC-SHA256 签名 webhook 投递、超时重试、投递记录审计 |
| IM 消息推送 | 任务待办/超时/实例终态事件推送企业微信、钉钉工作通知；渠道凭据按租户独立配置（AES-256-GCM 加密入库、接口不回显），个人中心绑定企微/钉钉账号，管理端 IM 通知配置页 + 测试发送 |

### 合同管理

| 功能 | 说明 |
|------|------|
| 合同模板 | tiptap3 在线富文本编辑器（工具栏图标化、高亮/字号/对齐/删除线/引用/水平线、分页参考虚线 + 页码角标），`{{变量}}` 芯片插入；版本管理（版本说明留痕、可回滚历史版本）；纸张 A 系列 + 信函 + B3、横竖方向、页边距三档（窄/正常/宽，Word 同口径）编辑器内直接调整且渲染全链路生效；模板图片附件按内容自动绑定/解绑 |
| 合同分类 | 树形分类（层级码、防环校验、仅叶子可挂模板）、左树筛选、增删改查与停启用 |
| 合同列表 | 按模板新建合同、表单变量回填预览（免保存可看）、手填合同编号（租户内查重，留空定稿自动生成）；FlowLong 审批集成——审批中可预览/打印（带『审批中』水印），定稿 PDF 自动生成归档附件走直链；PDF 预览独立全屏弹窗；备注字段（任意状态可改、不参与渲染与定稿快照）；导出 |

完整功能说明与 API 端点见 [合同模块手册](./docs-base/modules/contract-module.md)。

### AI 功能

| 功能 | 说明 |
|------|------|
| AI 文档管理 | 文档上传、智能摘要生成、对话问答 |
| 多模型对话 | 基于 Spring AI 直连 DeepSeek、Qwen、GLM、ERNIE 等 OpenAI 兼容模型，模型配置表驱动 |
| 文档解析 | PDF、DOCX、TXT 文档解析 |
| 流式响应 | SSE 实时流式输出（打字机效果，多 IP 节点容灾与坏节点冷却） |
| 思考过程流式 | 思考模型 reasoning 内容全链路透传，聊天/Agent 页实时展示思考过程，消除思考期反馈空窗 |
| 会话标题自动生成 | 首轮回复完成后按首条消息 AI 生成短标题，手动改名受保护、不覆盖 |
| Agent 编排 | LangGraph4j 多步编排：工具决策循环（SQL 查询/HTTP 抓取）、高危工具人工审批中断（可恢复）、执行步骤时间线与运行历史 |
| Agent 团队协作 | Supervisor 调度式多 Agent：主管按成员职责动态分派子任务，专家各自独立提示词/模型/工具白名单执行并汇报，流式汇总结论；对话与定时任务双入口触发 |
| Agent 定时任务 | cron 驱动的后台自动化（单 Agent 或团队），占位符模板输入，运行数据生命周期清理 |
| 用量统计 | AI 调用用量看板（总请求/成功率/总 Token/平均时延/失败次数汇总卡 + 明细），按日期与模型过滤 |

### 大屏管理

| 功能 | 说明 |
|------|------|
| 大屏列表 | 大屏 CRUD、按 code 访问、发布、复制、版本管理 |
| 大屏编辑器 | 基于 goView 拖拽式编辑器（iframe 嵌入），支持柱/线/饼/地图/散点等图表库 |
| 大屏渲染 | 公开访问 / 登录访问、主题切换、字段映射与自动保存草稿 |
| 数据源管理 | SQL / HTTP 两种类型，启用/禁用、缓存时长配置；敏感配置不返回列表 |
| SQL 白名单 | 表/列级白名单维护，三级风险等级（公开/内部/敏感） |
| 大屏安全 | SQL AST 校验 + 列级白名单 + HTTP SSRF 防护 + 数据源熔断器 |

### 打印管理

| 功能 | 说明 |
|------|------|
| 打印模板管理 | 模板 CRUD、按编号唯一（跨租户共享）、版本号、状态控制 |
| 模板设计器 | 基于 hiprint 的拖拽式设计器（拖元素/绑定字段/纸张/缩放/旋转/清空/导出 JSON） |
| 打印预览 | 浏览器原生打印预览（el-dialog 弹窗，打印区挂 body 顶层 + `@media print` visibility 隔离） |
| 按编号调用 | 业务方通过 `GET /admin-api/system/print-template/code/{code}` 取模板 JSON 后调用打印 |
| 打印 Demo | `/demo/hiprint` 提供按编号调用打印的示例页 |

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
| 模块管理 | 创建/删除业务模块 |
| API 文档 | springdoc 在线文档（Swagger UI） |
| 业务示例插件 | `forge-module-demo`：项目立项接入审批流完整实例，已插件化——`PluginDescriptor` 声明菜单与数据权限、`@PluginGuard` 请求闸、经 `PluginDataApi` 门面读底座数据，是接入插件体系的标准范例（含独立前端页面） |

### 主题系统

| 功能 | 说明 |
|------|------|
| 预设套餐 | 10 套精心搭配的视觉套餐（默认/极客紫/商务器/酷暗黑/日暮橙/琥珀琉璃/海洋青/薄荷青/青碧岛/青碧紧凑），每套含配色 + 布局 + 风格组合 |
| 明暗双模式 | 每个套餐都支持 light/dark 双版本，独立切换不互相影响 |
| 高级设置 | 三维度独立切换：调色板（蓝/紫/绿/红/橙/青/碧/自定义）、布局（侧栏/顶栏）、风格（扁平/玻璃/卡片/紧凑） |
| 系统默认主题 | 管理后台「品牌设置」可配置默认主题（三维度 + 明暗模式），跟随用户每次进入自动应用，手动调整后固定为个人选择 |
| 自定义色板 | 输入 HEX 主色，运行时自动派生 EP 颜色阶梯（light-3/5/7/9 + dark-2），实时预览 |
| 响应式布局 | 移动端始终为侧栏布局（顶栏在小屏自动回落），保证小屏可用性 |
| 错误降级 | localStorage 损坏、未知套餐 ID、不支持 backdrop-filter 等场景均静默降级 |
| 跨版本兼容 | 老 localStorage 数据自动迁移（preset → 三维度派生），用户无感知升级 |
| 设置持久化 | localStorage 持久化（key 为 `forge_admin-page-config`），不引入后端依赖 |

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

### 存量库增量升级（未引入 Flyway，按日期顺序手工执行）

全新建库执行 `sql/init*.sql` 已包含全部结构；已有数据库按下表逐个执行新增的升级脚本：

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
| `sql/upgrade-20261208-contract-orientation-width.sql` | 合同模板纸张方向列加宽，完整保存 `LANDSCAPE`（保留纵向默认值） |
| `sql/upgrade-20261209-agent-long-tasks.sql` | Agent 通用后台任务：创建共享 `ai_agent_task` 表并迁入旧合同起草任务（⚠ 执行前停止旧版服务的写入和调度） |
| `sql/upgrade-20261209-agent-task-in-flight.sql` | Agent 后台任务：补在途步骤标记 `step_in_flight`（⚠ 先停旧版工作节点再执行） |
| `sql/upgrade-20261209-agent-tool-approval-resume.sql` | Agent 工具审批：创建 `ai_agent_approval_resume`，持久化对话及团队的审批恢复任务（⚠ 升级前停止旧版审批执行者） |
| `sql/upgrade-20261209-agent-execution-profile.sql` | 业务 Agent 运行记录：补 `execution_profile` 与失败分类 `failure_code`（技能中心 1B 的前置，不存提示正文） |
| `sql/upgrade-20261209-agent-run-step-error-column.sql` | Agent 运行步骤：统一历史步骤表的 `error` 列映射，保留已有错误信息 |
| `sql/upgrade-20261209-contract-draft-task.sql` | 旧合同分章起草任务表 `ct_template_draft_task`（已被通用后台任务 `ai_agent_task` 取代，当前代码不再引用；从 v2.4.0 升级可跳过） |
| `sql/upgrade-20261216-agent-skills.sql` | Agent 技能绑定（1A）：`ai_agent_config` 补有序技能引用 `skill_bindings`，保留已有绑定 |
| `sql/upgrade-20261216-skill-center.sql` | 平台技能中心（1B）：`ai_skill`、`ai_skill_version`、`ai_skill_audit` 三表 + 权限和字典；须先完成 1A |
| `sql/upgrade-20261216-tenant-skills.sql` | 租户私有技能（1C）：五张表（私有技能、版本、授权、审计、团队绑定）+ 菜单权限；须先完成 1B |
| `sql/upgrade-20261216-agent-capabilities.sql` | Agent 能力配置（2A）：增加试跑按钮并关联角色 1（超级管理员）；须先完成 1C |
| `sql/upgrade-20261216-agent-knowledge.sql` | 知识与工具（2B）：授权表 `ai_agent_access`、风险字典及两个按钮；须先完成 2A |
| `sql/upgrade-20261216-bot-pilot.sql` | BOT 试点（3A）：岗位 `ai_bot` 与执行流水 `ai_bot_execution`、字典和菜单；须先完成 2B |
| `sql/upgrade-20261216-schedule-execution.sql` | 统一调度（3A+）：通用任务执行流水 `ai_agent_job_execution` 与展示字典；须先完成 3A |
| `sql/upgrade-20261216-permission-diagnosis.sql` | 用户权限诊断：用户管理和操作日志分别添加诊断与详情按钮（仅关联平台角色） |
| `sql/upgrade-20261217-bot-reports.sql` | BOT 汇报（3B）：汇报规则、事件与站内投递记录（`ai_bot_report_rule`、`ai_bot_report`），两类字典和三个操作权限；须先完成 3A+ |
| `sql/upgrade-20261217-ai-memory.sql` | 长期记忆（4A）：`ai_memory`、`ai_memory_setting`、`ai_memory_audit` 三表和授权字典（旧账号默认关闭） |
| `sql/upgrade-20261217-ai-experience.sql` | 经验复用（4B）：候选表 `ai_experience`、状态与驳回字典、验收和审阅权限 |
| `sql/upgrade-20261217-ai-menu-groups.sql` | AI 管理菜单按用途分组，补齐角色与套餐的目录关联（页面编号、路径、权限码、启停不变） |
| `sql/upgrade-20261217-ai-memory-reply.sql` | 长期记忆：`ai_memory` 补来源回复主键 `source_reply_id`（普通对话提取个人偏好）；须先完成 4A |
| `sql/upgrade-20261217-ai-application.sql` | 应用中心（5A-1）：个人应用偏好表 `ai_application_preference`、应用分类字典和入口 |
| `sql/upgrade-20261217-ai-task-center.sql` | 统一任务中心（5A-2）：业务运行补所属任务编号 `parent_task_id`、来源和状态字典、菜单；须先完成 5A-1 |
| `sql/upgrade-20261217-ai-task-detail.sql` | 任务详情与实时进度（5A-3）：当前步骤、心跳列、任务事件表 `ai_task_event` 和字典（需 DDL 与 TRIGGER 权限，⚠ 部署时暂停写入）；须先完成 5A-2 |
| `sql/upgrade-20261217-ai-evaluation.sql` | AI 评测中心（5B-1）：`ai_evaluation_set`、`ai_evaluation_batch`、`ai_evaluation_item` 三张租户表、五类字典和菜单；须先完成 5A-3 |
| `sql/upgrade-20261217-ai-evaluation-plus.sql` | 评测增强（5B-1+）：单侧结果增加 AI 裁判意见 `judge_json` 与并发占用时间（需 ALTER 权限）；须先完成 5B-1 |
| `sql/upgrade-20261217-ai-evaluation-scenario-cleanup.sql` | 评测场景改由业务 Agent 提供：逻辑删除旧的内置场景字典及字典项 |
| `sql/upgrade-20261217-sys-yes-no.sql` | 字典管理「系统内置」列：补通用是否字典（写入 `sys_dict_type`、`sys_dict_data`） |
| `sql/upgrade-20261217-contract-category-dict-cleanup.sql` | 合同分类树迁移完成后清理：逻辑删除已停用的内置合同分类字典及字典项 |
| `sql/upgrade-20261217-ai-evaluation-release.sql` | 租户试点实效与正式发布（5B-1.2）：试点批次、发布与回退字段（需 ALTER 及菜单、字典写权限，所有节点升级后再开放发布权限）；须先完成 5B-1+ |
| `sql/upgrade-20261217-ai-cost-budget.sql` | 成本与预算治理（5B-2）：`ai_cost_budget`、`ai_cost_period`、`ai_cost_call` 三张租户表、成本中心、权限和状态字典（不倒推历史账单，不启用硬限额） |
| `sql/upgrade-20261217-ai-experience-plus.sql` | 经验复用增强（4B+）：个人方法 `ai_personal_method`、贡献授权 `ai_experience_contribution`、平台副本 `ai_experience_copy`、权限和字典；须先完成 4B 与 5B-2 |
| `sql/upgrade-20261218-ai-personal-assistant.sql` | 个人智能助手（6A）：个人设置 `ai_assistant_setting`、单轮方法引用 `ai_assistant_method_use` 和独立菜单；须先完成 4B+ |
| `sql/upgrade-20261218-ai-mcp-tool.sql` | 只读 MCP 回执试点（6B）：租户开关 `ai_mcp_setting`、调用审计 `ai_mcp_call`、结果字典及菜单；须先完成 6A |
| `sql/upgrade-20261218-ai-mcp-service.sql` | MCP 服务管理增强（6B+）：租户服务表 `ai_mcp_service`、登记和汇总查询权限、调用类型字典；须先完成 6B |
| `sql/upgrade-20261218-ai-mcp-agent.sql` | 通用 MCP 工具与 Agent 集成（6C）：审计工具名、试查和对话调用权限及字典（需 ALTER 权限）；须先完成 6B+ |
| `sql/upgrade-20261218-ai-mcp-timeout.sql` | MCP 服务整轮超时及调用诊断：补 `timeout_seconds`、`timeout_detail` 两列；须先完成 6C |
| `sql/upgrade-20261218-ai-tool-approval.sql` | Agent 工具审批策略（6D）：白名单、待办补可空字段和查询索引，补齐展示字典（需 ALTER 与字典写权限）；须先完成 6C |
| `sql/upgrade-20261218-ai-mcp-public-read.sql` | GitHub 公开仓库免审批资格（6D+）：增加已核验仓库编号 `public_repository_id`（需 ALTER 权限）；须先完成 6D |
| `sql/upgrade-20261218-ai-mcp-verification-auth.sql` | MCP 仓库认证核验（6D++）：新增逐服务复用令牌的许可开关（需 ALTER 权限）；须先完成 6D+ |
| `sql/upgrade-20261218-ai-mcp-trace.sql` | MCP 调用追踪（6E）：调用审计补 `run_id`、`trace_json` 与索引（需 ALTER 权限）；须先完成 6D++ |
| `sql/upgrade-20261220-ai-chat-retry.sql` | Agent 运行重试：`ai_agent_run` 补 `retry_of_run_id`（每个原运行仅一条重试） |
| `sql/upgrade-20261220-ai-agent-creation.sql` | Agent 创建向导（7A）：全局 Agent 补创建模板来源 `creation_template`（所有节点升级后再使用创建向导） |
| `sql/upgrade-20261220-ai-bot-identity.sql` | BOT 服务身份（7B-1）：租户服务身份表 `ai_bot_identity`、调用归属及预算索引、按钮权限和调用来源；须先完成 6E，先升级数据库再更新应用 |
| `sql/upgrade-20261220-ai-bot-github.sql` | GitHub 项目巡检（7B-2）：岗位和执行尝试增加服务身份快照（⚠ 先升级数据库再部署全部节点）；须先完成 7B-1 |
| `sql/upgrade-20261221-ai-automation-center.sql` | AI 自动化中心（7B-2.1）：菜单、首次安装时的内置超管入口和计划类型字典；须先完成 AI 菜单分组与 7B-2 |
| `sql/upgrade-20261221-ai-team-handoff.sql` | 团队结构化分工（7C-2）：`ai_agent_team` 补 `task_plan`（全部后端节点升级后再启用） |
| `sql/upgrade-20261222-menu-new-window.sql` | 站内菜单新窗口打开：`sys_menu` 补新窗口开关 `is_new_window`（存量菜单默认当前窗口打开） |
| `sql/upgrade-20261223-project-approval.sql` | 项目立项（示例模块）：补齐已绑定实例的审批编号及终态完成时间，仅更新缺失字段 |
| `sql/upgrade-20261223-project-fields.sql` | 项目立项（示例模块）：补立项日期 `project_date`、开标时间 `bid_opening_time`、参标单位数 `bidder_count` |
| `sql/upgrade-20261223-ai-business-entry.sql` | 业务 AI 入口统一开关：补充 `sys_config` 缺失的内置键（同键记录均保留） |
| `sql/upgrade-20261223-ai-model-status.sql` | 模型配置页：补充启停和连接状态标签字典 |
| `sql/upgrade-20261223-sys-config-boolean.sql` | 系统布尔配置统一存储为 `true` / `false`（原 `1` / `0`） |

**v2.5.0 升级注意：**

1. 12-09 起的脚本存在前置依赖，同一天内请按上表行序执行，不要按文件名排序；标 ⚠ 的脚本须先停止对应的旧版节点。统一顺序为「备份数据库 → 停止旧版节点 → 执行脚本 → 部署后端 → 更新管理端」。
2. 上表脚本与模块 `apps/forge-server/**/db/migration/` 下内容相同的 `V*.sql` 二选一执行即可。
3. v2.5.0 另有 9 个变更只有 `db/migration/` 版本，升级时须一并执行，并按下述位置穿插进上表顺序：`V2026120701`、`V2026120702` 排在所有 Agent 脚本之前；12-08 的三个与 `upgrade-20261208` 同批；`V2026120907` 紧随 `upgrade-20261209-agent-task-in-flight` 之后；12-10 的三个排在 12-09 脚本之后。完整顺序见 [CHANGELOG](CHANGELOG.md) v2.5.0「升级须知」。表中 `forge-server/…` 指 `apps/forge-server/forge-server/src/main/resources/db/migration/`，`forge-module-ai/…`、`forge-module-contract/…` 分别指对应 `-biz` 模块的 `src/main/resources/db/migration/`。

| 模块迁移脚本 | 说明 |
|---------|------|
| `forge-server/…/V2026120701__agent_platform.sql` | Agent 底座：Agent 编码改全局唯一（`uk_tenant_agent_code` → `uk_agent_code`），`ai_agent_config` 补工具范围 `allowed_tools`；`ai_agent_run` 的 `input_summary`、`start_time` 两列仅在存在早期建表写错的旧列名时原位更名 |
| `forge-server/…/V2026120702__agent_config_runtime.sql` | Agent 运行设置纳入全局配置：`ai_agent_config` 补 `execution_mode`、`allowed_sources`、`tools_per_step`、`timeout_seconds`，迁移旧版流程诊断配置；须先执行 `V2026120701` |
| `forge-server/…/V2026120801__ai_usage_tenant_key.sql` | AI 日用量按租户去重：`ai_api_usage` 唯一键 `uk_user_model_date` → `uk_tenant_user_model_date` |
| `forge-server/…/V2026120802__ai_model_health.sql` | 模型配置：`ai_model_config` 补 `health_status`，区分人工启停与健康探测（旧状态 2 按停用保留） |
| `forge-server/…/V2026120803__agent_approved_operations.sql` | 新建 `ai_agent_operation`，`ai_agent_todo` 补 `approver_ids`，运行及待办页面补系统字典 |
| `forge-module-ai/…/V2026120907__agent_task_deadlines.sql` | Agent 后台任务：`ai_agent_task` 补 `deadline_time`、`step_deadline_time` 硬时限；须先执行通用后台任务与在途标记脚本 |
| `forge-server/…/V2026121001__dept_import_permission.sql` | 部门导入按钮权限（`sys_menu`、`sys_role_menu`、`sys_tenant_package_menu`）：平台和租户管理员默认授权，默认套餐开通 |
| `forge-server/…/V2026121002__dept_leader_user.sql` | 部门负责人：`sys_dept` 补 `leader_user_id` 与索引，回填可精确匹配的历史负责人 |
| `forge-module-contract/…/V2026121001__contract_review_access.sql` | 合同评审按钮权限与风险级别字典，默认授予超管；须先初始化合同模块菜单 |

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

### 后端多模块架构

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

### 大屏模块分层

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

### 前端表格组件（vxe-table）

所有列表页面统一使用 vxe-table，提供：
- 列自定义（显示/隐藏、排序、固定）
- 数据导出（CSV、HTML、XML、TXT）
- 打印功能
- 虚拟滚动（大数据量优化）
- 树形表格（菜单、部门）

**表格命名约定：** `sys{Module}Table`（如 `sysUserTable`、`sysRoleTable`）

### 大屏编辑器集成

goView 编辑器是独立的前端 SPA（`apps/forge-screen`），通过 iframe 嵌入到 `apps/forge-web/src/views/screen/editor/` 和 `preview/`：

- 编辑：用户在 goView 中拖拽组件、绑定 forge 数据源 → 自动保存草稿到后端 `config_draft`
- 渲染：访问 `/screen/render/{code}` → 加载正式 `config` → 渲染图表
- 数据源绑定：编辑器内 `executeDataSource(id, params)` 走 SQL 三道闸门 + 熔断器

### 动态路由

后端返回菜单树 → 转换为 Vue Router 配置 → 通过 `import.meta.glob` 解析组件 → `router.addRoute()` 添加路由。

### AI 能力架构

AI 能力全部在 Java 端实现（Spring AI 直连上游模型，无独立 AI 服务进程）：

- **LlmClient / SpringAiLlmClient** — LLM 门面：非流式对话 + SSE 流式（`{"content":"…"}` 增量帧 + `[DONE]` 结束帧）
- **OpenAiChatModelFactory** — 按 `ai_model_config` 表编程式构建/缓存模型实例（配置变更指纹失效重建）
- **TikaDocumentParser / DocumentSummarizer** — 文档解析（PDF/DOCX/TXT）与三风格摘要
- **ModelHealthProbe** — 模型可用性探测（max_tokens=1 探测，密钥无效自动置不可用）
- **Agent 编排（agent/）** — LangGraph4j 内核（图定义/注册表/执行器/MySQL 检查点）+ 两张内置图：单 Agent 对话图（图片理解→工具决策循环→高危审批中断→流式总结）与 `SupervisorTeamGraph` 团队协作图（主管调度分派 → 专家独立执行 → 汇报回填 → 流式汇总）；内置工具 `sql_query`（高危，SQL 安全层+租户改写）/`http_fetch`，团队成员可配白名单

四家 provider（DeepSeek/Qwen/GLM/ERNIE）统一走 OpenAI 兼容协议，端点与密钥在「系统管理 → AI 模型配置」维护。

**API 端点：** `/admin-api/ai/chat/**`、`/admin-api/ai/document/**`、`/admin-api/ai/model/**`、`/admin-api/ai/agent/**`（编排/运行/待办/定时任务）、`/admin-api/ai/team/**`（Agent 团队）

### 打印模板架构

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

### 权限控制

- **后端**：`@PreAuthorize("hasAuthority('system:user:list')")`
- **前端模板**：`v-permission="'system:user:add'"`
- **前端脚本**：`hasPermission('system:user:add')`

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
- 后台旧版刷新令牌缺少用户和租户绑定。升级后若续期提示失效，重新登录一次即可。
- 私有附件通过登录后的下载接口访问。使用对象存储时，私有附件所在存储桶或对象须禁止匿名读取，历史公网直链的访问权限由对象存储策略管理。
- 升级后可用 `docker compose ps` 确认四服务健康，`docker logs -f forge-admin-backend` 观察启动日志

## 配置说明

### 后端配置（application.yml）

| 配置项 | 默认值 |
|--------|--------|
| 服务端口 | 8180 |
| 数据库 | localhost:3306/forge_admin |
| Redis | localhost:6379 |
| JWT 密钥 | （生产环境请修改） |

### 前端环境变量

| 变量 | 开发环境 | 生产环境 |
|------|----------|----------|
| 后台 API 地址 | http://localhost:8180/admin-api | /admin-api |
| 移动端 API 地址 | http://localhost:8180/app-api | /app-api |
| 大屏编辑器地址 | http://localhost:8001 | /screen-app/ |

发布公开大屏后，从大屏列表复制「使用链接」。该链接携带租户标识，供匿名访问已发布的配置。

### 等保安全配置（application.yml）

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `forge.security.captcha.enabled` | true | 是否启用验证码 |
| `forge.security.captcha.length` | 4 | 验证码长度 |
| `forge.security.password.min-length` | 8 | 密码最小长度 |
| `forge.security.password.max-length` | 32 | 密码最大长度 |
| `forge.security.password.expire-days` | 90 | 密码有效期（天） |
| `forge.security.password.history-size` | 5 | 密码历史校验条数 |
| `forge.security.password.bcrypt-strength` | 12 | BCrypt 强度 |
| `forge.security.password.aes-key` | （必须配置） | AES-256 加密密钥 |
| `forge.security.login.max-fail-count` | 5 | 登录失败锁定阈值 |
| `forge.security.login.lock-minutes` | 15 | 锁定时长（分钟） |
| `forge.security.login.single-session` | true | 单点登录模式 |
| `forge.security.upload.max-size` | 10485760 | 文件上传大小限制（字节） |

**生产环境必填环境变量：**

| 变量 | 用途 |
|------|------|
| `APP_AES_KEY` | AES-256 加密密钥（32字节） |
| `JWT_SECRET` | JWT 签名密钥（≥256位） |
| `JASYPT_PASSWORD` | jasypt 配置解密密钥 |

### 大屏安全配置（application.yml）

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `forge.security.screen.allowed-hosts` | localhost / 127.0.0.1 / forge-server | HTTP 数据源 host 白名单（SSRF 防护） |
| `forge.security.screen.http-timeout-ms` | 5000 | HTTP 连接 + 读取超时（毫秒） |
| `forge.security.screen.http-max-body-bytes` | 1048576 | HTTP 响应体最大字节（1MB） |
| `forge.security.screen.require-https` | false | 是否强制 HTTPS（生产环境建议 true） |

### 多租户配置（application.yml）

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `forge.tenant.enable` | true | 是否启用多租户（false 时所有多租户能力关闭，回归单租户） |
| `forge.tenant.header` | X-Tenant-Id | 租户标识请求头名 |
| `forge.tenant.ignore-urls` | 登录/验证码/WebSocket 等 | 不需要 X-Tenant-Id 的 URL 白名单 |
| `forge.tenant.ignore-tables` | sys_menu / sys_role / sys_dict_* 等 | 跨租户共享表，不注入 tenant_id |
| `forge.tenant.ignore-caches` | dictData / sysConfig / menu / dept | 跨租户共享缓存，key 不加 tenantId 前缀 |

**多租户角色：**
| 角色 code | 角色 | 说明 |
|-----------|------|------|
| `SUPER_ADMIN` (id=1) | 平台超管（admin） | `account_type=2`，跨租户，可通过 `X-Tenant-Id` 切换操作租户 |
| `TENANT_ADMIN` (id=3) | 租户管理员 | 创建租户时自动生成，仅管本租户 |
| `USER` (id=2) | 普通用户 | 单租户内的普通成员 |

**多租户部署：**
- 全新初始化：直接执行 `sql/init.sql`（已集成多租户结构）

### 大屏模块

大屏模块提供两种使用方式：**全新初始化**使用 `sql/init-screen.sql`；**已有数据库增量更新**按版本号顺序手动执行模块的 `db/migration/` 脚本。

#### 全新初始化（`sql/init-screen.sql`）

`sql/init-screen.sql` 整合了模块 6 个增量脚本的全部内容（4 张表 + 7 条 SQL 白名单 + 19 条菜单/权限 + 4 条测试数据源），使用 `DROP TABLE IF EXISTS + CREATE TABLE` 模式可重复执行，仅用于一次性建库。脚本中已将 `V202607080` 的 `ALTER TABLE` 合并到 `sys_screen` 的建表语句，无需后续 `ALTER` 步骤。

```bash
mysql -u root -p forge_admin < sql/init.sql
mysql -u root -p forge_admin < sql/init-screen.sql
```

#### 增量脚本（参考）

`sql/init-screen.sql` 与模块下的增量脚本**互斥使用**。如需逐版本演进，可手动执行下列脚本（文件位于 `apps/forge-server/forge-module-screen/forge-module-screen-biz/src/main/resources/db/migration/`，命名遵循 `V{YYYYMMDD}{seq}__<description>.sql`）：

| 增量脚本 | 说明 |
|---------|------|
| `V202607041__create_screen_tables.sql` | 创建大屏主体、数据源、SQL 白名单 3 张表，并初始化白名单数据 |
| `V202607042__insert_screen_menu_permissions.sql` | 大屏管理目录、菜单与按钮权限种子数据 |
| `V202607080__add_screen_public_fields.sql` | 大屏主体增加 `is_public` / `access_type` 字段 |
| `V202607081__add_screen_role_table.sql` | 大屏角色授权表（access_type=1 时使用） |
| `V202607090__seed_test_data_sources.sql` | 测试数据源种子数据 |
| `V202607091__add_sql_whitelist_menu.sql` | SQL 白名单菜单与按钮权限种子数据 |

### 打印模板

`sys_print_template` 表在多租户 `ignore-tables` 白名单中（跨租户共享），不注入 tenant_id。

全新初始化使用 `sql/init.sql`（已集成 sys_print_template 表 + 菜单种子）。

详见 [docs-base/guide/print-template-guide.md](docs-base/guide/print-template-guide.md)。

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
| [docs-base/guide/data-permission-guide.md](docs-base/guide/data-permission-guide.md) | 数据权限(部门级 / 本人级)使用说明 |
| [docs-base/development/database-design-specification.md](docs-base/development/database-design-specification.md) | 数据库设计规范(字段命名、索引、关联关系) |
| [docs-base/development/module-development.md](docs-base/development/module-development.md) | 新建业务模块的开发向导(端到端流程) |
| [docs-base/development/agent-development-guide.md](docs-base/development/agent-development-guide.md) | Agent 开发指南（只读接入、取证工具、审批写入、后台任务和对话编排） |
| [docs-base/development/backend-development-specification.md](docs-base/development/backend-development-specification.md) | 后端开发规范(模块结构、分层模板、横切关注点) |
| [docs-base/development/frontend-development-specification.md](docs-base/development/frontend-development-specification.md) | 前端开发规范(API、页面模板、vxe-table、弹窗/抽屉) |
| [docs-base/development/field-translation-guide.md](docs-base/development/field-translation-guide.md) | 字段翻译与字典渲染（easy-trans 基础表翻译、DictLabelUtils 后端字典组装、前端 useDict 三链路分工） |
| [docs-base/guide/print-template-guide.md](docs-base/guide/print-template-guide.md) | 打印模板使用指南（hiprint 设计器/调用打印/多租户行为/常见问题） |
| [docs-base/modules/ai-module.md](docs-base/modules/ai-module.md) | AI 模块使用手册（多模型对话/文档解析摘要、模型配置管理、流式分工、API 端点） |
| [docs-base/modules/screen-module.md](docs-base/modules/screen-module.md) | 大屏模块使用手册（使用流程、API、SQL 白名单管理、安全护栏、故障排查） |
| [docs-base/modules/contract-module.md](docs-base/modules/contract-module.md) | 合同模板模块使用手册（模板编辑器/变量芯片、PDF 渲染与水印、审批集成、API 端点、数据库表） |
| [docs-base/guide/quartz-job-guide.md](docs-base/guide/quartz-job-guide.md) | 定时任务（Quartz）使用指南（JobHandler 接口约束、invoke_target 格式、开发与排查） |
| [docs-base/tenant-audit-20261025.md](docs-base/tenant-audit-20261025.md) | 全库租户化路径 A 治理审计报告（16 表改造记录、已知限制） |

## 许可证

MIT License
