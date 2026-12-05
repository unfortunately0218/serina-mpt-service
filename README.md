# MPTS 服务端（mpts-server）

MPTS（Merchandise Planning & Trading System）是面向唯品会 / 聚水潭渠道的电商运营中台服务端，覆盖商品主数据、多仓库存与断货预估、订单、经营分析、对账、支付、外部平台对接与系统权限。

| 项 | 内容 |
| --- | --- |
| 语言 / 框架 | Kotlin 2.2 + Spring Boot 4.0（JDK 21） |
| 数据层 | MySQL 8 + MyBatis-Plus，Redis（Lettuce 连接池） |
| 构建 | Gradle（`build.gradle`，可选 `--offline`） |
| 版本 | 1.2.0（`build.gradle` 的 `version`，页脚展示） |
| 开发端口 | 7192（dev） / 7193（prod） |

## 功能模块

| 模块目录 | 能力 |
| --- | --- |
| `product` | 商品主数据（款号 / 货号 / SKU）、导入任务、图片与异步缩略图、资质文件、唯品会价格体系、天气销售趋势 |
| `inventory` | 主仓 / 进货仓 / 云仓库存、箱库存、断货预估 |
| `order` | 聚水潭订单、爱库存订单、买家订单查询与导入 |
| `ecommerce` | 电商日报（天猫 / 拼多多 / 单店）、店铺与店铺目标、平台时间线、站外销售明细 |
| `compass` | 销售分析、款式监控、活动计划、分仓货号前缀配置 |
| `recon` | 线下对账（导入、核对、差异输出） |
| `payment` | 微信 / 支付宝等支付下单与异步回调 |
| `aikucun` | 爱库存商品、订单、销售与状态同步 |
| `storage` | 分片上传、存储迁移 |
| `ai` / `mcp` | 站内 AI 对话、MCP 服务与令牌管理 |
| `monitor` | 服务监控：概览、JVM、系统、线程、接口统计、数据源、Redis 键值、运行日志 |
| `system` / `user` | 用户、角色、权限、站点信息、系统配置、操作日志 |
| `notify` / `sms` / `ses` / `sign` | 通知、短信、邮件、签名相关能力 |

## 目录结构

```
src/main/kotlin/com/soofashion/mpts
├── common/                     # 统一返回、异常、拦截器、工具、启动初始化（AppInitConfig）
└── module/<业务模块>/
    ├── controller/             # HTTP 入口，统一 /api 前缀
    ├── service/                # 业务逻辑
    ├── dao/                    # MyBatis-Plus Mapper
    ├── entity/ dto/ vo/        # 数据模型
    └── ...
src/main/resources
├── application.properties      # 公共配置：数据源、Redis、上传目录、管理员初始化、MQ 线程数
├── application-dev.properties  # 开发环境：端口 7192，测试库，Redis 11 库
├── application-prod.properties # 生产环境：端口 7193，Redis 10 库
├── logback-spring.xml
├── static/sql/                 # table/ 建表、migrate/ 变更、data/ 权限种子
├── static/、templates/、report-templates/   # 静态资源、模板、报表模板
docs/                           # 设计文档（爱库存对接等）与历史 SQL
```

## 快速开始

### 1. 环境要求

- JDK 21
- MySQL 8.0（库名默认 `mpts_test` / `mpts`）
- Redis 6+（dev 用 11 库、prod 用 10 库，互不影响）

### 2. 关键配置项

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | 运行环境 | `dev` |
| `SERVER_PORT` | 生产端口 | `7193` |
| `DEV_DB_URL` / `DB_URL` | JDBC 地址 | 见 `application-dev/prod.properties` |
| `DB_USERNAME` / `DB_PASSWORD` | 数据库账号密码 | `root` / `123456` |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis 连接 | `127.0.0.1` / `6379` / 空 |
| `REDIS_DATABASE` | 生产 Redis 库号 | `10` |
| `LOGGING_FILE_PATH` | 日志目录 | `logs` |
| `system.user.account` / `system.user.password` | 首次启动创建的管理员账号 | `admin` / `123456` |

生产部署请用环境变量覆盖数据库、Redis 与管理员口令。

### 3. 启动与构建

```bash
# 开发运行（默认 dev，端口 7192）
./gradlew bootRun

# 仅编译检查
./gradlew compileKotlin

# 打包，产物在 build/libs，运行时指定 prod
SPRING_PROFILES_ACTIVE=prod ./gradlew bootJar
```

Windows 用 `gradlew.bat`。启动时 `AppInitConfig` 会补齐权限、菜单种子与基础配置，并在管理员账号不存在时用 `system.user.*` 创建；表结构与增量变更脚本在 `src/main/resources/static/sql` 下按需执行。

商品图片落在 `uploads/product`，缩略图缓存落在 `uploads/thumb-cache`，均相对启动目录；迁移服务器时需一并拷贝或改用对象存储。

## 接口约定

- 统一前缀 `/api`，返回 `ResponseResult { code, msg, data }`，`code` 直接取 HTTP 状态码。
- 来源校验：请求需带 `X-Header-A: SFA` 与 `X-Header-Key: md5(yyyyMMdd)`，不匹配返回 403「非法来源」。
- 鉴权：登录后携带 `Authorization: Bearer <accessToken>`；访问令牌过期用刷新令牌换新。
- 权限：接口用 `@RequiresPermission("模块:动作")` 声明权限码，权限数据来自 `AppInitConfig.menuPermissionSeeds`，在「系统管理 → 角色管理 → 权限」分配给角色；菜单按用户可见路径下发。

## 部署建议

1. `SPRING_PROFILES_ACTIVE=prod` 启动，监听 7193，前置 Nginx 反代并启用 HTTPS。
2. MySQL、Redis 只监听内网；`uploads` 挂持久盘并纳入备份。
3. 日志写入 `logs/mpts.log`，建议配合 logrotate 或日志采集。
4. 首次上线后修改 `admin` 初始密码，收敛角色权限。

## 相关文档

- `docs/aikucun-integration.md`、`docs/aikucun-module.md`：爱库存对接与模块说明
- `docs/sql/`：历史数据修正脚本
