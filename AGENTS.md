# 开发规范

修改代码前先读对应规范，并按文档末尾的检查清单自查。

| 改动范围 | 必读文档 |
| --- | --- |
| 管理端页面、组件和 API | [前端开发规范](docs-base/development/frontend-development-specification.md) |
| 后端接口和业务逻辑 | [后端开发规范](docs-base/development/backend-development-specification.md) |
| 建表、改表和字典数据 | [数据库设计规范](docs-base/development/database-design-specification.md) |
| 新业务模块 | [新模块开发向导](docs-base/development/module-development.md) |
| 字段翻译和字典渲染 | [字段翻译与字典渲染指南](docs-base/development/field-translation-guide.md) |

在仓库根目录运行 `pnpm run check:frontend` 校验管理端，运行 `pnpm run check:backend` 执行后端测试和架构检查。权限、事务、弹窗拆分和字典用法也要按规范逐项自查。项目架构和开发命令见 [CLAUDE.md](CLAUDE.md)。
