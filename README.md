# MPTS 服务端（mpts-server）

MPTS（Merchandise Planning & Trading System）是面向唯品会/聚水潭渠道的电商运营中台服务端，覆盖商品主数据、多仓库存与断货预估、订单、经营分析、对账、支付、外部平台对接与系统权限。

## 技术栈

| 类别 | 技术 |
|------|------|
| 语言/框架 | Kotlin 2.2 + Spring Boot 4.0（JDK 21） |
| 数据层 | MySQL 8 + MyBatis-Plus，Redis（Lettuce 连接池） |
| 构建工具 | Gradle |
| 版本 | 1.2.0 |
| 开发端口 | 7192（dev）/ 7193（prod） |

## 业务模块

| 模块 | 功能描述 |
|------|----------|
| `product` | 商品主数据（款号/货号/SKU）、导入任务、图片与异步缩略图、资质文件、唯品会价格体系、天气销售趋势 |
| `inventory` | 主仓/进货仓/云仓库存、箱库存、断货预估 |
| `order` | 聚水潭订单、爱库存订单、买家订单查询与导入 |
| `ecommerce` | 电商日报（天猫/拼多多/单店）、店铺与店铺目标、平台时间线、站外销售明细 |
| `compass` | 销售分析、款式监控、活动计划、分仓货号前缀配置 |
| `recon` | 线下对账（导入、核对、差异输出） |
| `payment` | 微信/支付宝等支付下单与异步回调 |
| `aikucun` | 爱库存商品、订单、销售与状态同步 |
| `storage` | 分片上传、存储迁移 |
| `ai` / `mcp` | 站内 AI 对话、MCP 服务与令牌管理 |
| `monitor` | 服务监控：概览、JVM、系统、线程、接口统计、数据源、Redis 键值、运行日志 |
| `system` / `user` | 用户、角色、权限、站点信息、系统配置、操作日志 |
| `notify` / `sms` / `ses` / `sign` | 通知、短信、邮件、签名相关能力 |

## 目录结构

```
src/main/kotlin/com/soofashion/mpts
├── common/                     # 统一返回、异常、拦截器、工具、启动初始化
└── module/<业务模块>/
    ├── controller/             # HTTP 入口
    ├── service/                # 业务逻辑
    ├── dao/                    # MyBatis-Plus Mapper
    ├── entity/ dto/ vo/        # 数据模型
    └── ...
src/main/resources
├── application.properties      # 公共配置
├── application-dev.properties  # 开发环境配置
├── application-prod.properties # 生产环境配置
├── logback-spring.xml
└── static/sql/                 # 建表脚本、变更脚本、权限种子
```

## 环境要求

- JDK 21
- MySQL 8.0+
- Redis 6+

## 关键配置

| 变量 | 说明 | 默认值 |
|------|------|--------|
| `SPRING_PROFILES_ACTIVE` | 运行环境 | `dev` |
| `SERVER_PORT` | 服务端口 | 7192/7193 |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | 数据库连接 | - |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis 连接 | 127.0.0.1/6379 |
| `system.user.account` / `password` | 初始管理员账号 | admin/123456 |

## 启动方式

```bash
# 开发环境运行
./gradlew bootRun

# 编译检查
./gradlew compileKotlin

# 生产打包
SPRING_PROFILES_ACTIVE=prod ./gradlew bootJar
```

## 接口规范

- 统一前缀：`/api`
- 返回格式：`ResponseResult { code, msg, data }`
- 来源校验：需携带 `X-Header-A: SFA` 与 `X-Header-Key: md5(yyyyMMdd)`
- 鉴权：登录后携带 `Authorization: Bearer <accessToken>`
- 权限：使用 `@RequiresPermission("模块:动作")` 注解声明

## 部署建议

1. 生产环境使用 `prod` 配置，监听 7193 端口，前置 Nginx 反向代理并启用 HTTPS
2. MySQL、Redis 只监听内网，uploads 目录挂载持久盘并纳入备份
3. 日志写入 `logs/mpts.log`，建议配合 logrotate 或日志采集
4. 首次上线后修改管理员初始密码，收敛角色权限

## 相关文档

- `docs/aikucun-integration.md` - 爱库存对接规格
- `docs/aikucun-module.md` - 爱库存模块实现说明
- `docs/sql/` - 历史数据修正脚本