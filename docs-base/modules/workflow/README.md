# 工作流模块文档

> 适用模块: `forge-module-workflow`
> 基于引擎: FlowLong 1.2.7（flowlong-spring-boot-starter，Boot3 兼容排除传递依赖）

---

## 文档清单(按阅读顺序)

| 序号 | 文档 | 目标读者 | 用途 |
|---|---|---|---|
| [01.workflow-usage.md](01.workflow-usage.md) | 使用说明 | 流程管理员 / 配置人员 / 最终用户 | 菜单导航、完整配置流程(含标题规则/发起范围)、分支节点选型、候选人策略、触发器使用、AI 审批与路由入口、待办/已办、实例跟踪与打印、紧急程度字典、状态码、迭代能力速览 |
| [02.condition-node-guide.md](02.condition-node-guide.md) | 条件节点指南 | 流程设计者 / 后端开发 | type=3/4 实际行为差异、SpEL 求值机制、变量缺失行为、兜底机制、AI 路由优先级、排查速查 |
| [03.trigger-bean-guide.md](03.trigger-bean-guide.md) | 触发器 Bean 开发指南 | 后端开发 | 自定义 @FlowLongTrigger Bean、AbstractFlowLongTrigger 抽象基类、4 种业务模式、反射调用 |
| [04.ai-approval-and-routing.md](04.ai-approval-and-routing.md) | AI 智能审批与智能路由 | 流程设计者 / 管理员 / 后端开发 | 两个 AI 能力对比、配置项、降级链与决策状态、审计表查询、注意事项与 FAQ |
| [05.business-callback-guide.md](05.business-callback-guide.md) | 业务回调(Webhook 事件订阅) | 外部系统集成方 / 流程管理员 / 后端开发 | 事件类型与引擎映射、投递重试机制、HMAC-SHA256 签名验签、载荷契约、接收方实现建议 |
| [06.business-integration-guide.md](06.business-integration-guide.md) | 业务模块接入对接步骤 | 业务后端开发 | 两种接入形态选型、businessKey 与业务表设计、发起对接(Java/HTTP)、Spring 事件/Webhook/触发器三种联动方式选型、状态回写幂等、安全租户注意、测试清单 |
| [07.im-notify-guide.md](07.im-notify-guide.md) | 审批消息 IM 推送 | 流程管理员 / 运维 / 后端开发 | 企微/钉钉工作通知：三类事件、渠道按租户配置、账号绑定、失败重试语义、FAQ |
| [08.form-assist-pilot.md](08.form-assist-pilot.md) | 流程智能填表试点 | 业务负责人 / 试点组织者 | 提取结果、用量、配对计时和 20 条预标注样本 |
| [09.process-finder-pilot.md](09.process-finder-pilot.md) | 自然语言找流程试点 | 业务负责人 / 试点组织者 | 首选与重选正确率、查找耗时、模型费用及关键词回退 |
| [10.form-review-pilot.md](10.form-review-pilot.md) | 表单智能审核试点 | 审批人 / 试点组织者 | 本地规则与模型各自发现的问题、误报与漏报、依据完整性、费用及真人计时方法 |
| [11.form-review-plus-pilot.md](11.form-review-plus-pilot.md) | 表单智能审核增强试点 | 审批人 / 试点组织者 | 两轮真实回答对照、重复追问与独立疑点、金额依据和费用核对 |

## 推荐阅读路径

```
新接手流程模块?
  → 01.workflow-usage.md (§1-5 概览,§7 触发器任务)

要配置条件路由?
  → 02.condition-node-guide.md (§2 type=3/4 行为差异,§3-4 处理流程)

要让 AI 参与审批/分支决策?
  → 04.ai-approval-and-routing.md (§1 先看两者区别)

要扩展触发器能力(写自定义 Bean)?
  → 03.trigger-bean-guide.md (§4 bean 模式,§7 抽象基类,§8 返回值约定)

要让外部系统接收流程事件(webhook)?
  → 05.business-callback-guide.md (§3 事件映射,§5 验签契约,§6 载荷字段)

要让业务单据接入审批流(端到端对接)?
  → 06.business-integration-guide.md (§2 形态选型,§4 业务表设计,§6 三种联动方式)

要让待办/终态消息推到企业微信/钉钉?
  → 07.im-notify-guide.md (§3 渠道配置,§4 账号绑定,§7 FAQ)

排错?
  → 02.condition-node-guide.md §9 排查速查
  → 03.trigger-bean-guide.md §10 调试与日志
  → 04.ai-approval-and-routing.md §5 AI FAQ
  → 05.business-callback-guide.md §9 回调 FAQ
  → 06.business-integration-guide.md §10 对接 FAQ
  → 07.im-notify-guide.md §7 IM 推送 FAQ
```

## 文档约定

- 所有文档之间的相对引用用 `[名称](序号.文件名.md)` 形式,例如 `[02.condition-node-guide.md §2.2](02.condition-node-guide.md#22-作为独立节点--条件不生效)`
- 编号用于**目录排序**和**明确优先级**,新文档按主题选下一个可用编号

## 暂未覆盖

以下内容暂未形成独立文档,需要查代码或新功能时再补:

- 大屏模块集成(用大屏渲染流程图)
- 流程性能调优(实例表分表、缓存策略)
