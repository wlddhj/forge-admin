# 配置说明

后端配置位于 `apps/forge-server/forge-server/src/main/resources/application.yml`，前端环境变量位于 `apps/forge-web/.env.*`。

## 后端配置（application.yml）

| 配置项 | 默认值 |
|--------|--------|
| 服务端口 | 8180 |
| 数据库 | localhost:3306/forge_admin |
| Redis | localhost:6379 |
| JWT 密钥 | （生产环境请修改） |

## 前端环境变量

| 变量 | 开发环境 | 生产环境 |
|------|----------|----------|
| 后台 API 地址 | http://localhost:8180/admin-api | /admin-api |
| 移动端 API 地址 | http://localhost:8180/app-api | /app-api |
| 大屏编辑器地址 | http://localhost:8001 | /screen-app/ |

发布公开大屏后，从大屏列表复制「使用链接」。该链接携带租户标识，供匿名访问已发布的配置。

## 等保安全配置（application.yml）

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
| `forge.security.login.single-session` | false | 单会话模式（同一账号只保留一个有效会话）；`application-prod.yml` 中为 `true` |
| `forge.security.upload.max-size` | 10485760 | 文件上传大小限制（字节） |

**生产环境必填环境变量：**

| 变量 | 用途 |
|------|------|
| `APP_AES_KEY` | AES-256 加密密钥（32字节） |
| `JWT_SECRET` | JWT 签名密钥（≥256位） |
| `JASYPT_PASSWORD` | jasypt 配置解密密钥 |

## 大屏安全配置（application.yml）

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `forge.security.screen.allowed-hosts` | localhost / 127.0.0.1 / forge-server | HTTP 数据源 host 白名单（SSRF 防护） |
| `forge.security.screen.http-timeout-ms` | 5000 | HTTP 连接 + 读取超时（毫秒） |
| `forge.security.screen.http-max-body-bytes` | 1048576 | HTTP 响应体最大字节（1MB） |
| `forge.security.screen.require-https` | false | 是否强制 HTTPS（生产环境建议 true） |

## 多租户配置（application.yml）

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

## 大屏模块

大屏模块提供两种使用方式：**全新初始化**使用 `sql/init-screen.sql`；**已有数据库增量更新**按版本号顺序手动执行模块的 `db/migration/` 脚本。

### 全新初始化（`sql/init-screen.sql`）

`sql/init-screen.sql` 整合了模块 6 个增量脚本的全部内容（4 张表 + 7 条 SQL 白名单 + 19 条菜单/权限 + 4 条测试数据源），使用 `DROP TABLE IF EXISTS + CREATE TABLE` 模式可重复执行，仅用于一次性建库。脚本中已将 `V202607080` 的 `ALTER TABLE` 合并到 `sys_screen` 的建表语句，无需后续 `ALTER` 步骤。

```bash
mysql -u root -p forge_admin < sql/init.sql
mysql -u root -p forge_admin < sql/init-screen.sql
```

### 增量脚本（参考）

`sql/init-screen.sql` 与模块下的增量脚本**互斥使用**。如需逐版本演进，可手动执行下列脚本（文件位于 `apps/forge-server/forge-module-screen/forge-module-screen-biz/src/main/resources/db/migration/`，命名遵循 `V{YYYYMMDD}{seq}__<description>.sql`）：

| 增量脚本 | 说明 |
|---------|------|
| `V202607041__create_screen_tables.sql` | 创建大屏主体、数据源、SQL 白名单 3 张表，并初始化白名单数据 |
| `V202607042__insert_screen_menu_permissions.sql` | 大屏管理目录、菜单与按钮权限种子数据 |
| `V202607080__add_screen_public_fields.sql` | 大屏主体增加 `is_public` / `access_type` 字段 |
| `V202607081__add_screen_role_table.sql` | 大屏角色授权表（access_type=1 时使用） |
| `V202607090__seed_test_data_sources.sql` | 测试数据源种子数据 |
| `V202607091__add_sql_whitelist_menu.sql` | SQL 白名单菜单与按钮权限种子数据 |

## 打印模板

`sys_print_template` 表在多租户 `ignore-tables` 白名单中（跨租户共享），不注入 tenant_id。

全新初始化使用 `sql/init.sql`（已集成 sys_print_template 表 + 菜单种子）。

详见 [打印模板使用指南](print-template-guide.md)。
