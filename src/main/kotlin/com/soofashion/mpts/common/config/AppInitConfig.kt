package com.soofashion.mpts.common.config

import com.soofashion.mpts.common.util.AESUtil
import com.soofashion.mpts.module.compass.service.CompassSummaryService
import com.soofashion.mpts.module.ecommerce.service.EcommerceSchema
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.service.SysUserService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.support.EncodedResource
import org.springframework.data.redis.core.RedisTemplate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.ScriptUtils
import javax.sql.DataSource

/**
 * 项目启动后统一初始化入口
 * 所有初始化逻辑都放这里，不乱、清晰、可排序
 */
@Configuration
class AppInitConfig {

    private val log = LoggerFactory.getLogger(AppInitConfig::class.java)

    /**
     * 初始化动作容错：对瞬时通信故障做有限重试（线性退避）。
     * 核心初始化（建表、管理员、签名客户端）失败时直接终止启动，避免进程看似正常、
     * 实际所有请求因缺表/缺签名客户端返回 403，表现为“登录不了”。
     * 非核心初始化失败仍只记录错误、不阻断启动。
     */
    private fun safeInit(
        name: String,
        attempts: Int = 3,
        critical: Boolean = false,
        action: () -> Unit
    ) {
        var last: Exception? = null
        for (i in 1..attempts) {
            try {
                action()
                return
            } catch (e: Exception) {
                last = e
                log.warn("初始化[{}]第{}/{}次失败: {}", name, i, attempts, e.message)
                if (i < attempts) Thread.sleep(1000L * i)
            }
        }
        if (critical) {
            log.error("初始化[{}]最终失败，应用终止，请检查数据库连接配置", name, last)
            throw IllegalStateException("初始化[$name]失败: ${last?.message}", last)
        }
        log.error("初始化[{}]最终失败，不阻断启动（网络恢复后重启可补录）", name, last)
    }

    /**
     * 建表脚本（幂等，全新库与老库都可重复执行）。
     * 顺序：用户/权限与配置在前，其余业务表按模块排列。
     */
    private val schemaScripts = listOf(
        "user.sql",
        "sys_config.sql",
        "app_secret.sql",
        "rsa_key_pair.sql",
        "verify_code.sql",
        "sys_operation_log.sql",
        "file_storage_record.sql",
        "import_task.sql",
        "product.sql",
        "product_sku.sql",
        "product_image.sql",
        "product_brand.sql",
        "product_qualification.sql",
        "product_shop_shelf.sql",
        "product_msn_price.sql",
        "vip_price_benchmark.sql",
        "vip_price_plan.sql",
        "vip_price_plan_warning.sql",
        "biz_order.sql",
        "biz_order_item.sql",
        "biz_order_log.sql",
        "pay_payment_record.sql",
        "warehouse_box_stock.sql",
        "cloud_warehouse_stock.sql",
        "warehouse_prefix_config.sql",
        "inventory_stockout_ignore.sql",
        "inventory_stockout_remark.sql",
        "inventory_stockout_replenish.sql",
        "inventory_in_transit.sql",
        "compass_sku_sales.sql",
        "weather_history_daily.sql",
        "vip_external_sales_detail.sql",
        "compass_msn_shelf.sql",
        "compass_monitor.sql",
        "tmall_daily_sales.sql",
        "pdd_daily_sales.sql",
        "aikucun_product.sql",
        "aikucun_order.sql",
        "aikucun_order_item.sql",
        "aikucun_publish_record.sql",
        "jst_order.sql",
        "ai_chat.sql",
        "mcp_token.sql",
        "product_export_scheme.sql",
        "automation.sql"
    )

    /**
     * 初始化数据库表结构：空库启动时自动建表，并补齐实体新增的列。
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE) // 最先执行
    fun initDatabaseSchema(
        dataSource: DataSource,
        jdbcTemplate: JdbcTemplate,
        redisTemplate: RedisTemplate<String, Any>,
        @Value("\${spring.datasource.url}") jdbcUrl: String
    ) = ApplicationRunner {
        log.info("数据库连接目标：{}", jdbcUrl)
        safeInit("数据库表结构", critical = true) {
            val freshDatabase = (jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables" +
                    " WHERE table_schema = DATABASE() AND table_name = 'sys_config'",
                Long::class.java
            ) ?: 0L) == 0L

            dataSource.connection.use { connection ->
                schemaScripts.forEach { name ->
                    ScriptUtils.executeSqlScript(
                        connection,
                        EncodedResource(ClassPathResource("static/sql/table/$name"), Charsets.UTF_8)
                    )
                }
            }

            ensureColumn(
                jdbcTemplate, "sys_user", "avatar",
                "ALTER TABLE sys_user ADD COLUMN avatar VARCHAR(500) NULL COMMENT '头像存储key' AFTER email"
            )
            ensureColumn(
                jdbcTemplate, "sys_user", "hidden_menu_paths",
                "ALTER TABLE sys_user ADD COLUMN hidden_menu_paths TEXT NULL COMMENT '个人隐藏菜单路径(JSON数组)' AFTER avatar"
            )
            ensureColumn(
                jdbcTemplate, "product_sku", "locked_stock",
                "ALTER TABLE product_sku ADD COLUMN locked_stock INT NOT NULL DEFAULT 0" +
                    " COMMENT '锁定库存(已下单未发货)' AFTER stock"
            )
            // SKU 维度价格：含税成本 / 唯品会底价
            ensureColumn(
                jdbcTemplate, "product_sku", "cost_price",
                "ALTER TABLE product_sku ADD COLUMN cost_price DECIMAL(10,2) NULL" +
                    " COMMENT '含税成本(SKU维度)' AFTER sale_price"
            )
            ensureColumn(
                jdbcTemplate, "product_sku", "floor_price",
                "ALTER TABLE product_sku ADD COLUMN floor_price DECIMAL(10,2) NULL" +
                    " COMMENT '唯品会底价(SKU维度)' AFTER cost_price"
            )
            ensureColumn(
                jdbcTemplate, "product_sku", "replenishable",
                "ALTER TABLE product_sku ADD COLUMN replenishable TINYINT(1) NOT NULL DEFAULT 1" +
                    " COMMENT '是否可补货(按颜色同步)' AFTER locked_stock"
            )
            ensureColumn(
                jdbcTemplate, "product", "spu_id",
                "ALTER TABLE product ADD COLUMN spu_id VARCHAR(64) NULL" +
                    " COMMENT 'SPU-ID(P_SPU，款级)' AFTER product_code"
            )
            ensureColumn(
                jdbcTemplate, "product", "supplier",
                "ALTER TABLE product ADD COLUMN supplier VARCHAR(128) NOT NULL DEFAULT ''" +
                    " COMMENT '供应商' AFTER brand_name"
            )
            ensureColumn(
                jdbcTemplate, "product", "supplier_code",
                "ALTER TABLE product ADD COLUMN supplier_code VARCHAR(64) NOT NULL DEFAULT ''" +
                    " COMMENT '供应商编码' AFTER supplier"
            )
            ensureColumn(
                jdbcTemplate, "product", "replenishable",
                "ALTER TABLE product ADD COLUMN replenishable TINYINT(1) NOT NULL DEFAULT 1" +
                    " COMMENT '是否可补货(款维度)' AFTER tags"
            )
            ensureColumn(
                jdbcTemplate, "product", "lead_time_days",
                "ALTER TABLE product ADD COLUMN lead_time_days INT NOT NULL DEFAULT 10" +
                    " COMMENT '货期天数(款维度)' AFTER replenishable"
            )
            ensureColumn(
                jdbcTemplate, "product", "replenish_moq",
                "ALTER TABLE product ADD COLUMN replenish_moq INT NOT NULL DEFAULT 0" +
                    " COMMENT '补货起订量(款维度)' AFTER lead_time_days"
            )
            // 起订量默认值改为 0（历史列默认值为 1）
            runCatching {
                jdbcTemplate.execute("ALTER TABLE product ALTER COLUMN replenish_moq SET DEFAULT 0")
            }
            ensureColumn(
                jdbcTemplate, "import_task", "payload_json",
                "ALTER TABLE import_task ADD COLUMN payload_json TEXT NULL" +
                    " COMMENT '提交参数JSON' AFTER file_name"
            )
            ensureColumn(
                jdbcTemplate, "product_sku", "product_code",
                "ALTER TABLE product_sku ADD COLUMN product_code VARCHAR(32) NULL" +
                    " COMMENT '商品ID(MID，货号级)' AFTER msn"
            )
            ensureColumn(
                jdbcTemplate, "product_sku", "sku_id",
                "ALTER TABLE product_sku ADD COLUMN sku_id VARCHAR(64) NULL" +
                    " COMMENT 'SKU-ID(尺码ID)' AFTER product_code"
            )
            ensureColumn(
                jdbcTemplate, "vip_price_plan", "remark",
                "ALTER TABLE vip_price_plan ADD COLUMN remark VARCHAR(255) NOT NULL DEFAULT ''" +
                    " COMMENT '备注' AFTER special_price"
            )
            // 对标价详情：单品活动、活动起止时间与历史最低价时间
            ensureColumn(
                jdbcTemplate, "vip_price_benchmark", "activity_id",
                "ALTER TABLE vip_price_benchmark ADD COLUMN activity_id VARCHAR(64) NOT NULL DEFAULT ''" +
                    " COMMENT '单品活动ID' AFTER hist_low_time"
            )
            ensureColumn(
                jdbcTemplate, "vip_price_benchmark", "activity_start_time",
                "ALTER TABLE vip_price_benchmark ADD COLUMN activity_start_time DATETIME NULL" +
                    " COMMENT '单品活动开始时间' AFTER activity_name"
            )
            ensureColumn(
                jdbcTemplate, "vip_price_benchmark", "activity_end_time",
                "ALTER TABLE vip_price_benchmark ADD COLUMN activity_end_time DATETIME NULL" +
                    " COMMENT '单品活动结束时间' AFTER activity_start_time"
            )
            // 聚水潭订单补齐应付/已付/抵扣金额三个维度
            ensureColumn(
                jdbcTemplate, "jst_order", "payable_amount",
                "ALTER TABLE jst_order ADD COLUMN payable_amount DECIMAL(14,2) NULL" +
                    " COMMENT '应付金额' AFTER product_amount"
            )
            ensureColumn(
                jdbcTemplate, "jst_order", "paid_amount",
                "ALTER TABLE jst_order ADD COLUMN paid_amount DECIMAL(14,2) NULL" +
                    " COMMENT '已付金额' AFTER payable_amount"
            )
            ensureColumn(
                jdbcTemplate, "jst_order", "deduction_amount",
                "ALTER TABLE jst_order ADD COLUMN deduction_amount DECIMAL(14,2) NULL" +
                    " COMMENT '抵扣金额' AFTER paid_amount"
            )
            // 断货预估备注有效期：到期后自动失效，历史备注为 NULL 不过期
            ensureColumn(
                jdbcTemplate, "inventory_stockout_remark", "expire_time",
                "ALTER TABLE inventory_stockout_remark ADD COLUMN expire_time DATETIME NULL" +
                    " COMMENT '备注有效期，到期后自动失效' AFTER remark"
            )

            // 云仓库存唯一键：历史库的 uk_barcode 会让「同条码多分仓」导入直接 Duplicate entry
            ensureCloudStockUniqueKey(jdbcTemplate)

            // 新库复用了旧 Redis 时，残留的配置/密钥缓存会与新库不一致（签名、解密都会出错）
            if (freshDatabase) {
                runCatching {
                    listOf("sys:config:*", "app:secret:*").forEach { pattern ->
                        redisTemplate.keys(pattern)
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { redisTemplate.delete(it) }
                    }
                }.onFailure {
                    log.warn("清理 Redis 旧缓存失败（不影响启动）: {}", it.message)
                }
                log.info("全新数据库，已清理 Redis 中的旧配置与密钥缓存")
            }
            log.info("数据库表结构初始化完成{}", if (freshDatabase) "（全新库）" else "")
        }
    }

    /**
     * 云仓库存唯一键修正（幂等）：
     * 1. 删除历史唯一键 uk_barcode（同条码会在多个分仓出现，会触发 Duplicate entry）；
     * 2. 确保 (barcode, branch_name) 联合唯一键存在；
     * 3. 确保 barcode 普通索引存在。
     */
    private fun ensureCloudStockUniqueKey(jdbcTemplate: JdbcTemplate) {
        val indexes = jdbcTemplate.queryForList(
            "SELECT DISTINCT index_name FROM information_schema.statistics" +
                " WHERE table_schema = DATABASE() AND table_name = 'cloud_warehouse_stock'",
            String::class.java
        ).map { it.lowercase() }.toSet()

        if ("uk_barcode" in indexes) {
            runCatching {
                jdbcTemplate.execute("ALTER TABLE cloud_warehouse_stock DROP INDEX uk_barcode")
                log.info("已移除云仓库存历史唯一键 uk_barcode")
            }.onFailure { log.warn("移除云仓库存旧唯一键 uk_barcode 失败：{}", it.message) }
        }
        if ("uk_barcode_branch" !in indexes) {
            runCatching {
                jdbcTemplate.execute(
                    "ALTER TABLE cloud_warehouse_stock" +
                        " ADD UNIQUE KEY uk_barcode_branch (barcode, branch_name)"
                )
                log.info("已为云仓库存补充联合唯一键 uk_barcode_branch")
            }.onFailure { log.warn("补充云仓库存联合唯一键失败（可能存在重复数据）：{}", it.message) }
        }
        if ("idx_barcode" !in indexes) {
            runCatching {
                jdbcTemplate.execute("ALTER TABLE cloud_warehouse_stock ADD KEY idx_barcode (barcode)")
            }.onFailure { log.warn("补充云仓库存 barcode 索引失败：{}", it.message) }
        }
    }

    private fun ensureColumn(jdbcTemplate: JdbcTemplate, table: String, column: String, ddl: String) {
        val count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM information_schema.columns" +
                " WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?",
            Long::class.java,
            table,
            column
        ) ?: 0L
        if (count == 0L) {
            jdbcTemplate.execute(ddl)
            log.info("已为表 {} 新增列 {}", table, column)
        }
    }

    /**
     * 初始化管理员用户
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1) // 建表之后
    fun initAdminUser(sysUserService: SysUserService) = ApplicationRunner {
        safeInit("管理员用户", critical = true) { sysUserService.initAdminUser() }
    }

    /**
     * 初始化默认签名客户端：与前端内置 appId 对应，缺失时创建（永久有效），
     * 否则全新部署后前端所有请求都会被签名拦截器拒绝。
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 2)
    fun initDefaultAppSecret(
        jdbcTemplate: JdbcTemplate,
        aesUtil: AESUtil,
        sysConfigService: SysConfigService
    ) = ApplicationRunner {
        safeInit("默认签名客户端", critical = true) {
            val exists = (jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM app_secret WHERE app_id = ?",
                Long::class.java,
                DEFAULT_APP_ID
            ) ?: 0L) > 0L
            if (!exists) {
                // 配置种子刚写入时可能命中 Redis 里的旧值，先失效再取 AES 密钥
                sysConfigService.refreshCache("sign.aes.key")
                jdbcTemplate.update(
                    "INSERT INTO app_secret(app_id, app_secret, enabled, secret_version, expire_time)" +
                        " VALUES(?, ?, 1, 1, NULL)",
                    DEFAULT_APP_ID,
                    aesUtil.encrypt(DEFAULT_APP_SECRET)
                )
                log.info("已创建默认签名客户端 {}", DEFAULT_APP_ID)
            }
        }
    }

    companion object {
        /** 前端内置的联调凭据（mpt-desktop/src/utils/http/index.ts） */
        private const val DEFAULT_APP_ID = "VEV%SMog0P)#JBzl"
        private const val DEFAULT_APP_SECRET = "MPUz7tuAN5UA(7SvvmJO!#ACwO#T)I1("
    }

    /**
     * 初始化操作日志表（幂等，避免遗漏手工执行 DDL）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 5)
    fun initOperationLogTable(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("操作日志表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS sys_operation_log(
                    id bigint auto_increment primary key comment '日志ID',
                    user_id bigint default null comment '操作人ID',
                    username varchar(64) default null comment '操作人账号',
                    module varchar(64) not null comment '功能模块',
                    action varchar(64) not null comment '操作动作',
                    log_type varchar(16) not null default 'OPERATION' comment '日志类型：OPERATION/AUTH/PAGE_VIEW',
                    request_method varchar(16) default null comment 'HTTP方法',
                    request_uri varchar(512) default null comment '请求地址',
                    controller_method varchar(255) default null comment '后端方法',
                    params text comment '请求参数（已脱敏）',
                    ip varchar(64) default null comment '客户端IP',
                    user_agent varchar(500) default null comment 'User-Agent',
                    status tinyint not null default 1 comment '结果：1成功 0失败',
                    error_msg varchar(1000) default null comment '失败原因',
                    duration_ms bigint not null default 0 comment '耗时(毫秒)',
                    create_time datetime not null default current_timestamp comment '操作时间',
                    key idx_create_time(create_time),
                    key idx_user_time(user_id, create_time),
                    key idx_module_time(module, create_time),
                    key idx_type_time(log_type, create_time)
                ) engine=innodb default charset=utf8mb4 comment '系统操作日志'
                """.trimIndent()
            )
        }
    }

    /**
     * 罗盘销售明细的行唯一键必须是 (stat_date, product_id)：
     * 同一货号可能对应多个商品ID，按 (stat_date, msn) 唯一会让同日两条互相覆盖。
     * 先加新键再删旧键，新键创建失败（如已存在重复商品行）时保留旧键。
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 6)
    fun initCompassSkuSalesUniqueKey(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("罗盘销售明细唯一键") {
            val tableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'compass_sku_sales'",
                Long::class.java
            ) ?: 0L
            if (tableCount > 0) {
                val existing = jdbcTemplate.queryForList(
                    "SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'compass_sku_sales'",
                    String::class.java
                ).toSet()
                if ("uk_date_product" !in existing) {
                    val start = System.currentTimeMillis()
                    jdbcTemplate.execute(
                        "ALTER TABLE compass_sku_sales ADD UNIQUE KEY uk_date_product(stat_date, product_id)"
                    )
                    log.info("已创建罗盘销售明细唯一键 uk_date_product，耗时 {}ms", System.currentTimeMillis() - start)
                }
                if ("uk_date_msn" in existing) {
                    jdbcTemplate.execute("ALTER TABLE compass_sku_sales DROP INDEX uk_date_msn")
                    log.info("已删除罗盘销售明细旧唯一键 uk_date_msn")
                }
            }
        }
    }

    /**
     * 补齐罗盘销售明细的查询索引（生产大表缺失索引会让明细/分析页超时）。
     * 索引已存在则跳过，创建失败不阻断启动。
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 6)
    fun initCompassSkuSalesIndexes(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("罗盘销售明细索引") {
            val tableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'compass_sku_sales'",
                Long::class.java
            ) ?: 0L
            if (tableCount > 0) {
                val existing = jdbcTemplate.queryForList(
                    "SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema = DATABASE() AND table_name = 'compass_sku_sales'",
                    String::class.java
                ).toSet()
                val required = linkedMapOf(
                    // 按货号查首次出现日期/最近成交价的覆盖索引
                    "idx_msn_stat" to
                        "CREATE INDEX idx_msn_stat ON compass_sku_sales(msn, stat_date, sales_qty, sales_amount)",
                    // 货号销售明细默认按 stat_date/sales_amount 倒序分页，避免全表 filesort
                    "idx_date_amount_id" to
                        "CREATE INDEX idx_date_amount_id ON compass_sku_sales(stat_date, sales_amount, id)",
                    // 款式监控/商品列表：按款号查首日、区间聚合、去重货号数与近30天销量，避免逐行回表
                    "idx_osn_stat" to
                        "CREATE INDEX idx_osn_stat ON compass_sku_sales(osn, stat_date, msn, sales_qty)",
                    // 新品动销分析：按货号区间聚合指标，覆盖索引避免回表
                    "idx_msn_stat_metrics" to
                        "CREATE INDEX idx_msn_stat_metrics ON compass_sku_sales(msn, stat_date, sales_qty, sales_amount, exposure_uv, detail_uv, customer_count)",
                    // 单品分析：额外聚合收藏数/加购数，延伸覆盖索引避免大区间回表
                    "idx_msn_stat_metrics_v2" to
                        "CREATE INDEX idx_msn_stat_metrics_v2 ON compass_sku_sales(msn, stat_date, sales_qty, sales_amount, exposure_uv, detail_uv, favorite_count, cart_uv, customer_count)",
                    // 选款弹窗分类下拉：DISTINCT 分类走覆盖索引 group-by
                    "idx_category" to
                        "CREATE INDEX idx_category ON compass_sku_sales(category_name)"
                )
                required.forEach { (name, ddl) ->
                    if (name !in existing) {
                        val start = System.currentTimeMillis()
                        jdbcTemplate.execute(ddl)
                        log.info("已创建罗盘销售明细索引 {}，耗时 {}ms", name, System.currentTimeMillis() - start)
                    }
                }
            }
        }
    }

    /**
     * 补齐罗盘销售明细的拒退列（新导入会把拒退数量/金额写入，老库需补列）。
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 6)
    fun initCompassSkuSalesRejectColumns(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("罗盘销售明细拒退列") {
            val tableCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'compass_sku_sales'",
                Long::class.java
            ) ?: 0L
            if (tableCount > 0) {
                val columns = jdbcTemplate.queryForList(
                    "SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'compass_sku_sales'",
                    String::class.java
                ).map { it.lowercase() }.toSet()
                if ("reject_qty" !in columns) {
                    jdbcTemplate.execute(
                        "ALTER TABLE compass_sku_sales ADD COLUMN reject_qty INT NOT NULL DEFAULT 0 COMMENT '拒退数量' AFTER sales_qty"
                    )
                    log.info("已为罗盘销售明细新增拒退数量列")
                }
                if ("reject_amount" !in columns) {
                    jdbcTemplate.execute(
                        "ALTER TABLE compass_sku_sales ADD COLUMN reject_amount DECIMAL(14,2) NOT NULL DEFAULT 0 COMMENT '拒退金额' AFTER reject_qty"
                    )
                    log.info("已为罗盘销售明细新增拒退金额列")
                }
            }
        }
    }

    /**
     * 初始化罗盘分析汇总表：建表后若为空则后台构建，不阻塞启动。
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 7)
    fun initCompassSummaryTables(summaryService: CompassSummaryService) = ApplicationRunner {
        safeInit("罗盘分析汇总表") { summaryService.initialize() }
    }

    /**
     * 初始化文件存储相关默认配置（INSERT IGNORE，不覆盖已配置值）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    fun initStorageConfig(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        val rows = listOf(
            arrayOf("storage.provider", "local", "文件存储提供商(local/aliyun/tencent)，默认本地"),
            arrayOf("storage.local.base-path", "uploads/product", "本地存储落盘根目录(相对项目根)"),
            arrayOf("storage.local.url-prefix", "/uploads", "本地存储访问URL前缀"),
            arrayOf("storage.temp.dir", "uploads/temp", "分片上传临时目录"),
            arrayOf("storage.aliyun.endpoint", "", "阿里云OSS地域节点(如 oss-cn-hangzhou.aliyuncs.com)"),
            arrayOf("storage.aliyun.access-key-id", "", "阿里云OSS AccessKey ID"),
            arrayOf("storage.aliyun.access-key-secret", "", "阿里云OSS AccessKey Secret"),
            arrayOf("storage.aliyun.bucket-name", "", "阿里云OSS Bucket名称"),
            arrayOf("storage.aliyun.url-prefix", "", "阿里云OSS自定义域名/CDN前缀(可选)"),
            arrayOf("storage.aliyun.key-prefix", "", "阿里云OSS对象前缀(可选，如 mpts，新文件存为 前缀/md5.ext)"),
            arrayOf("storage.tencent.secret-id", "", "腾讯云COS SecretId"),
            arrayOf("storage.tencent.secret-key", "", "腾讯云COS SecretKey"),
            arrayOf("storage.tencent.region", "", "腾讯云COS地域(如 ap-guangzhou)"),
            arrayOf("storage.tencent.bucket-name", "", "腾讯云COS Bucket(含APPID)"),
            arrayOf("storage.tencent.url-prefix", "", "腾讯云COS自定义域名/CDN前缀(可选)"),
            arrayOf("storage.tencent.key-prefix", "", "腾讯云COS对象前缀(可选，如 mpts，新文件存为 前缀/md5.ext)")
        )
        safeInit("存储默认配置") {
            jdbcTemplate.batchUpdate(
                "INSERT IGNORE INTO sys_config(config_key, config_value, remark) VALUES(?,?,?)",
                rows
            )
        }
    }

    /**
     * 初始化短信/邮件/验证码登录相关默认配置（INSERT IGNORE，不覆盖已配置值）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 20)
    fun initSmsSesVerifyConfig(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        val rows = listOf(
            // 短信：签名与模板按服务商分开存，互不影响
            arrayOf("sms.current_provider", "aliyun", "短信服务商(aliyun/tencent/volcengine)"),
            arrayOf("sms.aliyun.sign_name", "", "阿里云短信签名"),
            arrayOf("sms.aliyun.template.login", "", "阿里云登录短信模板CODE"),
            arrayOf("sms.aliyun.template.register", "", "阿里云注册短信模板CODE"),
            arrayOf("sms.aliyun.template.change_password", "", "阿里云修改密码短信模板CODE"),
            arrayOf("sms.aliyun.template.change_phone_number", "", "阿里云换绑手机短信模板CODE"),
            arrayOf("sms.aliyun.template.change_email", "", "阿里云换绑邮箱短信模板CODE"),
            arrayOf("sms.aliyun.access_key_id", "", "阿里云短信 AccessKey ID"),
            arrayOf("sms.aliyun.access_key_secret", "", "阿里云短信 AccessKey Secret"),
            arrayOf("sms.tencent.sign_name", "", "腾讯云短信签名"),
            arrayOf("sms.tencent.template.login", "", "腾讯云登录短信模板ID"),
            arrayOf("sms.tencent.template.register", "", "腾讯云注册短信模板ID"),
            arrayOf("sms.tencent.template.change_password", "", "腾讯云修改密码短信模板ID"),
            arrayOf("sms.tencent.template.change_phone_number", "", "腾讯云换绑手机短信模板ID"),
            arrayOf("sms.tencent.template.change_email", "", "腾讯云换绑邮箱短信模板ID"),
            arrayOf("sms.tencent.secret_id", "", "腾讯云短信 SecretId"),
            arrayOf("sms.tencent.secret_key", "", "腾讯云短信 SecretKey"),
            arrayOf("sms.tencent.sdk_app_id", "", "腾讯云短信 SDK AppId"),
            arrayOf("sms.volcengine.sign_name", "", "火山引擎短信签名"),
            arrayOf("sms.volcengine.template.login", "", "火山引擎登录短信模板ID"),
            arrayOf("sms.volcengine.template.register", "", "火山引擎注册短信模板ID"),
            arrayOf("sms.volcengine.template.change_password", "", "火山引擎修改密码短信模板ID"),
            arrayOf("sms.volcengine.template.change_phone_number", "", "火山引擎换绑手机短信模板ID"),
            arrayOf("sms.volcengine.template.change_email", "", "火山引擎换绑邮箱短信模板ID"),
            arrayOf("sms.volcengine.account", "", "火山引擎短信账号"),
            arrayOf("sms.volcengine.access_key_id", "", "火山引擎短信 AccessKey ID"),
            arrayOf("sms.volcengine.access_key_secret", "", "火山引擎短信 AccessKey Secret"),
            // 邮件：发件人邮箱与模板按服务商分开存；SMTP 发件人沿用 ses.smtp.from
            arrayOf("ses.current_provider", "smtp", "邮件服务商(smtp/aliyun/tencent)"),
            arrayOf("ses.aliyun.email_address", "", "阿里云发件人邮箱"),
            arrayOf("ses.aliyun.template.login", "", "阿里云登录邮件模板ID"),
            arrayOf("ses.aliyun.template.register", "", "阿里云注册邮件模板ID"),
            arrayOf("ses.aliyun.template.change_password", "", "阿里云修改密码邮件模板ID"),
            arrayOf("ses.aliyun.template.change_phone_number", "", "阿里云换绑手机邮件模板ID"),
            arrayOf("ses.aliyun.template.change_email", "", "阿里云换绑邮箱邮件模板ID"),
            arrayOf("ses.aliyun.access_key_id", "", "阿里云邮件 AccessKey ID"),
            arrayOf("ses.aliyun.access_key_secret", "", "阿里云邮件 AccessKey Secret"),
            arrayOf("ses.tencent.email_address", "", "腾讯云发件人邮箱"),
            arrayOf("ses.tencent.template.login", "", "腾讯云登录邮件模板ID"),
            arrayOf("ses.tencent.template.register", "", "腾讯云注册邮件模板ID"),
            arrayOf("ses.tencent.template.change_password", "", "腾讯云修改密码邮件模板ID"),
            arrayOf("ses.tencent.template.change_phone_number", "", "腾讯云换绑手机邮件模板ID"),
            arrayOf("ses.tencent.template.change_email", "", "腾讯云换绑邮箱邮件模板ID"),
            arrayOf("ses.tencent.secret_id", "", "腾讯云邮件 SecretId"),
            arrayOf("ses.tencent.secret_key", "", "腾讯云邮件 SecretKey"),
            arrayOf("ses.tencent.region", "ap-hongkong", "腾讯云邮件地域(ap-hongkong/ap-guangzhou)"),
            arrayOf("ses.volcengine.email_address", "", "火山引擎发件人邮箱"),
            arrayOf("ses.volcengine.template.login", "", "火山引擎登录邮件模板ID"),
            arrayOf("ses.volcengine.template.register", "", "火山引擎注册邮件模板ID"),
            arrayOf("ses.volcengine.template.change_password", "", "火山引擎修改密码邮件模板ID"),
            arrayOf("ses.volcengine.template.change_phone_number", "", "火山引擎换绑手机邮件模板ID"),
            arrayOf("ses.volcengine.template.change_email", "", "火山引擎换绑邮箱邮件模板ID"),
            arrayOf("ses.volcengine.account", "", "火山引擎邮件账号"),
            arrayOf("ses.volcengine.access_key_id", "", "火山引擎邮件 AccessKey ID"),
            arrayOf("ses.volcengine.access_key_secret", "", "火山引擎邮件 AccessKey Secret"),
            arrayOf("ses.smtp.host", "", "SMTP 服务器地址(如 smtp.qq.com)"),
            arrayOf("ses.smtp.port", "465", "SMTP 端口(SSL 一般465/STARTTLS 587)"),
            arrayOf("ses.smtp.ssl", "true", "SMTP 是否启用SSL直连"),
            arrayOf("ses.smtp.auth", "true", "SMTP 是否需要账号认证"),
            arrayOf("ses.smtp.username", "", "SMTP 登录账号(一般同发件人)"),
            arrayOf("ses.smtp.password", "", "SMTP 授权码/密码"),
            arrayOf("ses.smtp.from", "", "SMTP 发件人(留空则用 ses.email_address)"),
            // 验证码
            arrayOf("verify.expire.ms", "300000", "验证码有效期(毫秒)"),
            arrayOf("verify.code.length", "6", "验证码位数"),
            arrayOf("verify.resend.interval.seconds", "60", "重发间隔(秒)"),
            arrayOf("verify.daily.limit", "10", "单联系方式每日发送上限"),
            arrayOf("verify.max.error.times", "5", "单验证码允许错误次数"),
            arrayOf("verify.log-only", "true", "仅记录日志不真正下发渠道(联调)")
        )
        safeInit("短信/邮件/验证码默认配置") {
            jdbcTemplate.batchUpdate(
                "INSERT IGNORE INTO sys_config(config_key, config_value, remark) VALUES(?,?,?)",
                rows
            )
        }
    }

    /**
     * 把旧的通用短信签名/模板、通用发件人邮箱一次性搬到「当前服务商」的键下。
     * 只填空值，已有按服务商配置的不覆盖；旧键保留不动，仅作历史数据。
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 21)
    fun migrateSmsSesProviderConfig(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("短信/邮件按服务商配置迁移") {
            val values = jdbcTemplate.queryForList("SELECT config_key, config_value FROM sys_config")
                .associate {
                    (it["config_key"] as? String).orEmpty() to (it["config_value"] as? String).orEmpty()
                }
            val smsProvider = values["sms.current_provider"].orEmpty().ifBlank { "aliyun" }
            val sesProvider = values["ses.current_provider"].orEmpty().ifBlank { "smtp" }

            val targets = mutableListOf<Pair<String, String>>() // targetKey to legacyKey
            targets += "sms.$smsProvider.sign_name" to "sms.sign_name"
            val templateTypes = listOf(
                "login", "register", "change_password", "change_phone_number", "change_email"
            )
            templateTypes.forEach {
                targets += "sms.$smsProvider.template.$it" to "sms.template.$it"
            }
            if (sesProvider == "smtp") {
                targets += "ses.smtp.from" to "ses.email_address"
            } else {
                targets += "ses.$sesProvider.email_address" to "ses.email_address"
            }
            templateTypes.forEach {
                targets += "ses.$sesProvider.template.$it" to "ses.template.$it"
            }

            targets.forEach { (targetKey, legacyKey) ->
                val legacyValue = values[legacyKey].orEmpty()
                if (legacyValue.isBlank() || values[targetKey].orEmpty().isNotBlank()) return@forEach
                jdbcTemplate.update(
                    "UPDATE sys_config SET config_value = ? WHERE config_key = ?",
                    legacyValue, targetKey
                )
                log.info("配置迁移：{} -> {}", legacyKey, targetKey)
            }
        }
    }

    /**
     * 初始化商品导出任务表与导入默认品牌配置
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 25)
    fun initProductExportConfig(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("商品导出任务表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_export_task(
                    id bigint auto_increment primary key comment '任务ID',
                    task_type varchar(16) not null comment '任务类型：EXCEL/IMAGES',
                    status varchar(16) not null default 'PENDING' comment '状态：PENDING/PROCESSING/COMPLETED/FAILED',
                    file_name varchar(255) not null default '' comment '导出文件名',
                    storage_key varchar(512) default null comment '导出文件存储key',
                    file_size bigint not null default 0 comment '文件大小(字节)',
                    item_count int not null default 0 comment '导出商品数',
                    image_count int not null default 0 comment '导出图片数（仅图片包）',
                    params_json text comment '导出参数快照',
                    error_message varchar(500) default null comment '失败原因',
                    created_by varchar(64) not null default '' comment '创建人',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    key idx_operator_id(created_by, id)
                ) engine=innodb default charset=utf8mb4 comment '商品导出任务'
                """.trimIndent()
            )
        }
        safeInit("商品默认品牌配置") {
            jdbcTemplate.batchUpdate(
                "INSERT IGNORE INTO sys_config(config_key, config_value, remark) VALUES(?,?,?)",
                listOf(
                    arrayOf("product.default-brand-sn", "", "商品导入默认品牌SN（Excel 未填写品牌SN时使用，需在品牌管理中维护）")
                )
            )
        }
    }

    /**
     * 初始化品牌档案表：建表并从既有商品回填品牌（名称与SN绑定）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 26)
    fun initProductBrandTable(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("商品品牌档案表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_brand(
                    id bigint auto_increment primary key comment '品牌ID',
                    brand_sn varchar(32) not null comment '品牌SN',
                    brand_name varchar(64) not null comment '品牌名称',
                    remark varchar(255) not null default '' comment '备注',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    unique key uk_brand_sn(brand_sn)
                ) engine=innodb default charset=utf8mb4 comment '品牌档案'
                """.trimIndent()
            )
            jdbcTemplate.update(
                """
                INSERT IGNORE INTO product_brand(brand_sn, brand_name)
                SELECT TRIM(brand_sn), MAX(TRIM(brand_name)) FROM product
                WHERE TRIM(brand_sn) <> '' AND TRIM(brand_name) <> ''
                GROUP BY TRIM(brand_sn)
                """.trimIndent()
            )
        }
    }

    /**
     * 初始化前端商城上架 SKU 表（与唯品会 SKU 状态相互独立，无记录视为未上架）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 28)
    fun initProductShopShelfTable(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("商城上架SKU表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_shop_shelf(
                    id bigint auto_increment primary key comment '主键',
                    osn varchar(64) not null default '' comment '款号',
                    msn varchar(128) default null comment '货号',
                    sku_id bigint not null comment 'SKU ID（product_sku.id）',
                    barcode varchar(32) not null default '' comment '条码',
                    shelf_status tinyint(1) not null default 0 comment '商城上架状态：1-上架，0-下架',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    unique key uk_shop_sku(sku_id),
                    key idx_shop_osn(osn),
                    key idx_shop_barcode(barcode)
                ) engine=innodb default charset=utf8mb4 comment '前端商城上架SKU'
                """.trimIndent()
            )
        }
    }

    /**
     * 初始化爱库存违禁词表，并内置一组常见极限词/医疗词（INSERT IGNORE，可停用/删除）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 27)
    fun initAikucunForbiddenWords(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("爱库存违禁词表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS aikucun_forbidden_word(
                    id bigint auto_increment primary key comment '主键',
                    word varchar(64) not null comment '违禁词',
                    category varchar(32) not null default '' comment '分类',
                    remark varchar(255) not null default '' comment '备注',
                    enabled tinyint(1) not null default 1 comment '是否启用',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    unique key uk_word(word)
                ) engine=innodb default charset=utf8mb4 comment '爱库存违禁词'
                """.trimIndent()
            )
            val seeds = listOf(
                "国家级", "最高级", "最佳", "第一品牌", "顶级", "绝对", "独家", "唯一",
                "首个", "首选", "万能", "100%", "纯天然", "无副作用", "包治百病",
                "史无前例", "前所未有", "独一无二", "全国第一", "世界第一", "假一赔十",
                "无效退款", "根治", "零风险", "最低价", "全网最低", "史上最低"
            )
            jdbcTemplate.batchUpdate(
                "INSERT IGNORE INTO aikucun_forbidden_word(word, category, remark) VALUES(?,?,?)",
                seeds.map { arrayOf(it, "极限词", "系统内置，可停用或删除") }
            )
        }
    }

    /**
     * 初始化线下业务对账三张表：批次、明细、门店提成配置
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 29)
    fun initOfflineReconTables(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("线下对账批次表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS offline_recon_batch(
                    id bigint auto_increment primary key comment '批次ID',
                    period varchar(7) not null comment '账期 YYYY-MM',
                    batch_name varchar(128) not null default '' comment '批次名称',
                    status varchar(16) not null default 'COMPLETED' comment '状态：COMPLETED/FAILED',
                    raw_file_name varchar(255) not null default '' comment '原始表文件名',
                    tmall_file_name varchar(255) not null default '' comment '天猫账单文件名',
                    vip_file_name varchar(255) not null default '' comment '唯品会结算文件名',
                    manual_file_name varchar(255) not null default '' comment '手工调货文件名',
                    raw_count int not null default 0 comment '原始表行数',
                    manual_count int not null default 0 comment '手工调货行数',
                    matched_count int not null default 0 comment '平台账单命中行数',
                    unmatched_count int not null default 0 comment '平台账单未命中行数',
                    refund_count int not null default 0 comment '发生退款的行数',
                    excluded_count int not null default 0 comment '拒绝/已取消仅记录行数',
                    payable_total decimal(16,2) not null default 0 comment '买家应付货款合计',
                    paid_total decimal(16,2) not null default 0 comment '买家实付金额合计',
                    refund_total decimal(16,2) not null default 0 comment '退款金额合计',
                    final_paid_total decimal(16,2) not null default 0 comment '最终实付金额合计',
                    commission_total decimal(16,2) not null default 0 comment '店长提成合计',
                    error_message varchar(1000) default null comment '失败原因',
                    created_by varchar(64) not null default '' comment '导入人',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    unique key uk_period(period)
                ) engine=innodb default charset=utf8mb4 comment '线下业务对账批次'
                """.trimIndent()
            )
        }
        safeInit("线下对账明细表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS offline_recon_order(
                    id bigint auto_increment primary key comment '明细ID',
                    batch_id bigint not null comment '批次ID',
                    period varchar(7) not null comment '账期 YYYY-MM',
                    platform varchar(16) not null default '' comment '平台：TMALL/VIP/OTHER',
                    source_type varchar(16) not null default 'SHOP' comment '来源：SHOP衣销易/MANUAL手工调货',
                    shop_order_no varchar(64) not null default '' comment '电商订单号',
                    outbound_no varchar(64) not null default '' comment '出库单号',
                    origin_order_no varchar(64) not null default '' comment '原始订单号',
                    store_name varchar(128) not null default '' comment '所属门店',
                    pay_time datetime default null comment '支付时间',
                    dispatch_time datetime default null comment '分单时间',
                    ship_time datetime default null comment '发货时间',
                    order_status varchar(32) not null default '' comment '原始表订单状态',
                    warehouse varchar(64) not null default '' comment '电商仓库',
                    mall varchar(64) not null default '' comment '电商商城',
                    receiver varchar(64) not null default '' comment '收货人',
                    phone varchar(64) not null default '' comment '联系电话',
                    address varchar(512) not null default '' comment '收货地址',
                    style_no varchar(128) not null default '' comment '款号',
                    quantity int not null default 1 comment '数量',
                    order_total decimal(14,2) not null default 0 comment '原始表订单总额',
                    express_company varchar(64) not null default '' comment '快递公司',
                    express_no varchar(64) not null default '' comment '快递单号',
                    express_status varchar(32) not null default '' comment '快递状态',
                    match_status varchar(16) not null default '' comment 'MATCHED/NOT_FOUND/DUPLICATE/EXCLUDED',
                    platform_status varchar(64) not null default '' comment '平台订单状态',
                    refund_status varchar(16) not null default 'UNKNOWN' comment 'NONE/PARTIAL/REFUNDED/UNPAID/UNKNOWN',
                    excluded tinyint(1) not null default 0 comment '是否仅记录不计算',
                    refunded tinyint(1) not null default 0 comment '是否无最终实付',
                    payable_amount decimal(14,2) not null default 0 comment '买家应付货款',
                    paid_amount decimal(14,2) not null default 0 comment '买家实付金额',
                    refund_amount decimal(14,2) not null default 0 comment '退款金额',
                    final_paid_amount decimal(14,2) not null default 0 comment '最终实付金额',
                    commission_rate decimal(8,4) not null default 0.0500 comment '店长提成比例(基于最终实付金额)',
                    commission_amount decimal(14,2) not null default 0 comment '店长提成',
                    remark varchar(255) not null default '' comment '备注',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    key idx_batch(batch_id),
                    key idx_period_store(period, store_name),
                    key idx_period_platform(period, platform),
                    key idx_origin(origin_order_no),
                    key idx_express(express_no)
                ) engine=innodb default charset=utf8mb4 comment '线下业务对账明细'
                """.trimIndent()
            )
        }
        safeInit("线下对账门店配置表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS offline_recon_store(
                    id bigint auto_increment primary key comment '门店ID',
                    store_name varchar(128) not null comment '门店名称',
                    manager_name varchar(64) not null default '' comment '店长姓名',
                    commission_rate decimal(8,4) not null default 0.0500 comment '提成比例(基于最终实付金额)',
                    remark varchar(255) not null default '' comment '备注',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    unique key uk_store_name(store_name)
                ) engine=innodb default charset=utf8mb4 comment '线下门店提成配置'
                """.trimIndent()
            )
        }
    }

    /**
     * 唯品会活动计划表（幂等建表）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 32)
    fun initVipActivityPlanTable(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("唯品会活动计划表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS vip_activity_plan(
                    id bigint auto_increment primary key comment '主键',
                    main_plan_id varchar(32) not null default '' comment '主计划ID',
                    main_plan_name varchar(255) not null default '' comment '主计划名称',
                    activity_desc text null comment '活动说明',
                    sub_plan_id varchar(32) default null comment '子计划ID（导入幂等键）',
                    sub_plan_name varchar(255) not null default '' comment '子计划名称',
                    price_level varchar(32) not null default '-' comment '价格等级/活动等级；- 表示未分级',
                    activity_type varchar(32) not null default '' comment '活动类型',
                    start_date datetime not null comment '活动开始时间（精确到秒）',
                    end_date datetime not null comment '活动结束时间（精确到秒）',
                    remark varchar(500) not null default '' comment '可编辑备注',
                    source varchar(16) not null default 'IMPORT' comment '来源：IMPORT/MANUAL',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    unique key uk_sub_plan_id(sub_plan_id),
                    key idx_type_date(activity_type, start_date),
                    key idx_date_range(start_date, end_date),
                    key idx_level(price_level)
                ) engine=innodb default charset=utf8mb4 comment '唯品会活动计划'
                """.trimIndent()
            )
            // 活动时间由日期升级为精确到秒
            val startDateType = jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns" +
                    " WHERE table_schema = DATABASE() AND table_name = 'vip_activity_plan'" +
                    " AND column_name = 'start_date'",
                String::class.java
            )
            if (startDateType != null && startDateType.equals("date", ignoreCase = true)) {
                jdbcTemplate.execute(
                    "ALTER TABLE vip_activity_plan" +
                        " MODIFY COLUMN start_date datetime NOT NULL COMMENT '活动开始时间（精确到秒）'," +
                        " MODIFY COLUMN end_date datetime NOT NULL COMMENT '活动结束时间（精确到秒）'"
                )
                log.info("活动计划时间列已升级为 datetime")
            }
        }
    }

    /**
     * 电商日销数据表（天猫 / 拼多多），幂等建表
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 25)
    fun initEcommerceTables(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("电商日销数据表") {
            jdbcTemplate.execute(EcommerceSchema.TMALL_DDL)
            jdbcTemplate.execute(EcommerceSchema.PDD_DDL)
            jdbcTemplate.execute(EcommerceSchema.CUSTOM_SHOP_DDL)
            jdbcTemplate.execute(EcommerceSchema.BUILTIN_SHOP_CODE_DDL)
            jdbcTemplate.execute(EcommerceSchema.SHOP_SORT_DDL)
            jdbcTemplate.execute(EcommerceSchema.SHOP_DAILY_DDL)
            jdbcTemplate.execute(EcommerceSchema.SHOP_TARGET_DDL)
            jdbcTemplate.execute(EcommerceSchema.SHOP_YEAR_TARGET_DDL)
            ensureShopCodeLength(jdbcTemplate, "ecommerce_custom_shop")
            ensureShopCodeLength(jdbcTemplate, "ecommerce_builtin_shop_code")
        }
    }

    /** 旧库 shop_code 为 VARCHAR(64)，代号上限放开到 128 后需要加宽 */
    private fun ensureShopCodeLength(jdbcTemplate: JdbcTemplate, table: String) {
        val length = jdbcTemplate.queryForObject(
            "SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = 'shop_code'",
            Long::class.java,
            table
        )
        if (length != null && length < 128) {
            jdbcTemplate.execute(
                "ALTER TABLE `$table` MODIFY COLUMN `shop_code` VARCHAR(128) NOT NULL COMMENT '店铺代号'"
            )
        }
    }

    /**
     * 初始化 MCP 访问令牌表（幂等建表）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 31)
    fun initMcpTokenTable(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("MCP 访问令牌表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS mcp_token(
                    id bigint auto_increment primary key comment '主键',
                    name varchar(50) not null comment '名称/用途',
                    token_hash char(64) not null comment '令牌 SHA-256 摘要',
                    token_prefix varchar(16) not null comment '令牌前缀（展示用）',
                    owner_id bigint null comment '创建人ID',
                    owner_name varchar(64) null comment '创建人',
                    last_used_time datetime null comment '最近使用时间',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    unique key uk_token_hash(token_hash)
                ) engine=innodb default charset=utf8mb4 comment 'MCP 访问令牌'
                """.trimIndent()
            )
        }
    }

    /**
     * 初始化商品资质表：款级设置、质检报告、标签图、面料成分证明
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 32)
    fun initProductQualificationTables(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("商品资质表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_qualification(
                    osn varchar(64) not null primary key comment '款号',
                    fabric_proof_required tinyint(1) not null default 0 comment '是否需要面料成分证明',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    creator varchar(64) default null comment '更新人'
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品资质设置'
                """.trimIndent()
            )
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_qualification_report(
                    id bigint auto_increment primary key comment '质检报告ID',
                    osn varchar(64) not null comment '款号',
                    color varchar(128) not null default '' comment '颜色（空=全部颜色）',
                    part varchar(128) not null default '' comment '部位（空=全部部位）',
                    storage_key varchar(512) not null comment '文件存储key',
                    file_name varchar(255) not null default '' comment '原始文件名',
                    file_size bigint not null default 0 comment '文件大小(字节)',
                    content_type varchar(128) not null default '' comment '内容类型',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    creator varchar(64) default null comment '创建人',
                    key idx_pq_report_osn(osn),
                    key idx_pq_report_key(storage_key)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品质检报告'
                """.trimIndent()
            )
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_qualification_label(
                    id bigint auto_increment primary key comment '标签图ID',
                    osn varchar(64) not null comment '款号',
                    storage_key varchar(512) not null comment '文件存储key',
                    file_name varchar(255) not null default '' comment '原始文件名',
                    file_size bigint not null default 0 comment '文件大小(字节)',
                    content_type varchar(128) not null default '' comment '内容类型',
                    position int not null default 0 comment '排序',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    creator varchar(64) default null comment '创建人',
                    key idx_pq_label_osn(osn)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品标签图'
                """.trimIndent()
            )
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_qualification_fabric(
                    id bigint auto_increment primary key comment '面料成分证明ID',
                    osn varchar(64) not null comment '款号',
                    storage_key varchar(512) not null comment '文件存储key',
                    file_name varchar(255) not null default '' comment '原始文件名',
                    file_size bigint not null default 0 comment '文件大小(字节)',
                    content_type varchar(128) not null default '' comment '内容类型',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    creator varchar(64) default null comment '创建人',
                    key idx_pq_fabric_osn(osn)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品面料成分证明'
                """.trimIndent()
            )
            // 质检报告补齐材质、报告编号列（盖章模板按列输出）
            val reportColumns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns" +
                    " WHERE table_schema = DATABASE() AND table_name = 'product_qualification_report'",
                String::class.java
            ).map { it.lowercase() }.toSet()
            if ("material" !in reportColumns) {
                jdbcTemplate.execute(
                    "ALTER TABLE product_qualification_report ADD COLUMN material varchar(255)" +
                        " NOT NULL DEFAULT '' COMMENT '部位材质' AFTER part"
                )
                log.info("已为质检报告新增材质列")
            }
            if ("report_no" !in reportColumns) {
                jdbcTemplate.execute(
                    "ALTER TABLE product_qualification_report ADD COLUMN report_no varchar(128)" +
                        " NOT NULL DEFAULT '' COMMENT '质检报告编号' AFTER material"
                )
                log.info("已为质检报告新增报告编号列")
            }

            // 与 product.osn 保持同一排序规则，避免关联查询出现 1267 混排错误
            listOf(
                "product_qualification",
                "product_qualification_report",
                "product_qualification_label",
                "product_qualification_fabric"
            ).forEach { table ->
                val collation = jdbcTemplate.queryForObject(
                    "SELECT TABLE_COLLATION FROM information_schema.tables" +
                        " WHERE table_schema = DATABASE() AND table_name = ?",
                    String::class.java,
                    table
                )
                if (collation != null && collation != "utf8mb4_general_ci") {
                    jdbcTemplate.execute(
                        "ALTER TABLE `$table` CONVERT TO CHARACTER SET utf8mb4" +
                            " COLLATE utf8mb4_general_ci"
                    )
                }
            }
        }
    }

    /**
     * 清仓计划表：计划、计划款式（款级审批）、计划审批人
     */
    @Bean
    fun initProductClearanceTables(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("清仓计划表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_clearance_plan(
                    id bigint auto_increment primary key comment '计划ID',
                    name varchar(64) not null comment '计划名称',
                    status tinyint not null default 0 comment '0-草稿 1-审批中 2-待推进 3-已推进',
                    remark varchar(500) not null default '' comment '备注',
                    creator_id bigint default null comment '创建人ID',
                    creator varchar(64) not null default '' comment '创建人账号',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
                    submit_time datetime default null comment '提交审批时间',
                    start_time datetime default null comment '推进时间',
                    key idx_pcp_status(status),
                    key idx_pcp_creator(creator)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '清仓计划'
                """.trimIndent()
            )
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_clearance_plan_style(
                    id bigint auto_increment primary key comment '款式ID',
                    plan_id bigint not null comment '计划ID',
                    osn varchar(64) not null comment '款号',
                    style_name varchar(255) not null default '' comment '款名快照',
                    msn varchar(64) default null comment '主货号快照',
                    category varchar(128) not null default '' comment '三级品类快照',
                    market_price decimal(10,2) not null default 0 comment '市场价快照',
                    sale_price decimal(10,2) not null default 0 comment '销售价快照',
                    status tinyint not null default 0 comment '0-待审批 1-允许清仓 2-不允许清仓',
                    approver varchar(64) default null comment '审批人账号',
                    approve_remark varchar(500) not null default '' comment '审批备注',
                    approve_time datetime default null comment '审批时间',
                    create_time datetime not null default current_timestamp comment '加入时间',
                    unique key uk_pcps_plan_osn(plan_id, osn),
                    key idx_pcps_osn(osn),
                    key idx_pcps_status(status)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '清仓计划款式'
                """.trimIndent()
            )
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_clearance_plan_approver(
                    id bigint auto_increment primary key comment '审批人ID',
                    plan_id bigint not null comment '计划ID',
                    username varchar(64) not null comment '审批人账号',
                    nickname varchar(64) not null default '' comment '审批人昵称快照',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    unique key uk_pcpa_plan_user(plan_id, username),
                    key idx_pcpa_user(username)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '清仓计划审批人'
                """.trimIndent()
            )
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS product_clearance_plan_style_approval(
                    id bigint auto_increment primary key comment '审批记录ID',
                    plan_id bigint not null comment '计划ID',
                    style_id bigint not null comment '清仓款式ID',
                    osn varchar(64) not null comment '款号',
                    username varchar(64) not null comment '审批人账号',
                    nickname varchar(64) not null default '' comment '审批人昵称快照',
                    approved tinyint not null default 1 comment '1-允许清仓 0-不允许清仓',
                    remark varchar(500) not null default '' comment '审批备注',
                    approve_time datetime not null default current_timestamp comment '审批时间',
                    unique key uk_pcpsa_style_user(style_id, username),
                    key idx_pcpsa_plan_user(plan_id, username),
                    key idx_pcpsa_style(style_id)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '清仓计划款级审批记录'
                """.trimIndent()
            )
            // 与 product.osn 保持同一排序规则，避免关联查询出现混排错误
            listOf(
                "product_clearance_plan",
                "product_clearance_plan_style",
                "product_clearance_plan_approver",
                "product_clearance_plan_style_approval"
            ).forEach { table ->
                val collation = jdbcTemplate.queryForObject(
                    "SELECT TABLE_COLLATION FROM information_schema.tables" +
                        " WHERE table_schema = DATABASE() AND table_name = ?",
                    String::class.java,
                    table
                )
                if (collation != null && collation != "utf8mb4_general_ci") {
                    jdbcTemplate.execute(
                        "ALTER TABLE `$table` CONVERT TO CHARACTER SET utf8mb4" +
                            " COLLATE utf8mb4_general_ci"
                    )
                }
            }
        }
    }

    /**
     * 站内通知表：审批待办提醒按接收人一行存储，已读后不再计入未读角标
     */
    @Bean
    fun initNotificationTable(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("站内通知表") {
            jdbcTemplate.execute(
                """
                CREATE TABLE IF NOT EXISTS sys_notification(
                    id bigint auto_increment primary key comment '通知ID',
                    username varchar(64) not null comment '接收人账号',
                    type varchar(32) not null default 'clearance' comment '通知类型',
                    title varchar(128) not null default '' comment '标题',
                    content varchar(500) not null default '' comment '内容',
                    link varchar(255) not null default '' comment '点击跳转路由',
                    biz_type varchar(32) not null default '' comment '业务类型',
                    biz_id bigint default null comment '业务ID',
                    read_flag tinyint not null default 0 comment '0-未读 1-已读',
                    read_time datetime default null comment '已读时间',
                    create_time datetime not null default current_timestamp comment '创建时间',
                    key idx_sn_user_read(username, read_flag),
                    key idx_sn_biz(biz_type, biz_id)
                ) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '站内通知'
                """.trimIndent()
            )
        }
    }

    /**
     * 补齐菜单权限（按 code 幂等插入，并授予管理员角色）
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 30)
    fun initMenuPermissions(jdbcTemplate: JdbcTemplate) = ApplicationRunner {
        safeInit("菜单权限") {
            val adminRoleId = jdbcTemplate.queryForList(
                "SELECT id FROM sys_role WHERE role_code = 'ROLE_ADMIN'",
                Long::class.java
            ).firstOrNull()

            fun grant(permissionId: Long) {
                if (adminRoleId == null) return
                jdbcTemplate.update(
                    "INSERT IGNORE INTO sys_role_permission(role_id, permission_id) VALUES (?, ?)",
                    adminRoleId,
                    permissionId
                )
            }

            fun ensureTree(parentId: Long, seed: MenuPermissionSeed): Long {
                val id = ensurePermission(jdbcTemplate, parentId, seed)
                grant(id)
                seed.children.forEach { ensureTree(id, it) }
                return id
            }

            menuPermissionSeeds.forEach { ensureTree(0, it) }
            migrateFunctionViewGrants(jdbcTemplate)
            cleanupObsoletePermissions(jdbcTemplate)
            migrateProductFunctionGrants(jdbcTemplate)
            migrateAutomationFunctionGrants(jdbcTemplate)
            flattenCompassAnalysisMenu(jdbcTemplate)
        }
    }

    /**
     * 商品功能权限细分的一次性迁移：导出货表、计算销售分层、编辑补货/供应商信息从
     * 原来的导出、编辑权限中拆出，先给持有旧权限的角色补授，避免升级后功能突然不可用。
     */
    private fun migrateProductFunctionGrants(jdbcTemplate: JdbcTemplate) {
        val marker = "permission.product-function-split-migrated"
        val migrated = jdbcTemplate.queryForList(
            "SELECT config_key FROM sys_config WHERE config_key = ?",
            String::class.java,
            marker
        ).isNotEmpty()
        if (migrated) return

        val grants = mapOf(
            "product:list:export" to listOf("product:list:offering-export"),
            "product:list:edit" to listOf(
                "product:list:tier-calc",
                "product:list:replenish-edit",
                "product:list:supplier-edit"
            )
        )
        grants.forEach { (sourceCode, targetCodes) ->
            targetCodes.forEach { targetCode ->
                jdbcTemplate.update(
                    """
                    INSERT IGNORE INTO sys_role_permission(role_id, permission_id)
                    SELECT rp.role_id, np.id
                    FROM sys_role_permission rp
                    JOIN sys_permission op ON op.id = rp.permission_id
                    JOIN sys_permission np ON np.code = ?
                    WHERE op.code = ?
                    """.trimIndent(),
                    targetCode,
                    sourceCode
                )
            }
        }
        jdbcTemplate.update(
            "INSERT IGNORE INTO sys_config(config_key, config_value, remark) VALUES(?,?,?)",
            marker,
            "1",
            "商品功能权限细分迁移标记"
        )
    }

    /**
     * 自动化功能权限细分的一次性迁移：运行、删除、启停、分享从原来粗粒度的查看/管理权限中拆出，
     * 先给持有旧权限的角色补授新权限，避免升级后原有操作突然不可用；
     * 已拥有公共脚本库的用户同时补授「管理公共脚本库」，否则将无法继续维护自己的库。
     */
    private fun migrateAutomationFunctionGrants(jdbcTemplate: JdbcTemplate) {
        val marker = "permission.automation-function-split-migrated"
        val migrated = jdbcTemplate.queryForList(
            "SELECT config_key FROM sys_config WHERE config_key = ?",
            String::class.java,
            marker
        ).isNotEmpty()
        if (migrated) return

        val grants = mapOf(
            "automation:script:view" to listOf("automation:script:run"),
            "automation:script:manage" to listOf("automation:script:delete"),
            "automation:schedule:manage" to listOf(
                "automation:schedule:run",
                "automation:schedule:toggle",
                "automation:schedule:share",
                "automation:schedule:delete"
            )
        )
        grants.forEach { (sourceCode, targetCodes) ->
            targetCodes.forEach { targetCode ->
                jdbcTemplate.update(
                    """
                    INSERT IGNORE INTO sys_role_permission(role_id, permission_id)
                    SELECT rp.role_id, np.id
                    FROM sys_role_permission rp
                    JOIN sys_permission op ON op.id = rp.permission_id
                    JOIN sys_permission np ON np.code = ?
                    WHERE op.code = ?
                    """.trimIndent(),
                    targetCode,
                    sourceCode
                )
            }
        }
        jdbcTemplate.update(
            """
            INSERT IGNORE INTO sys_role_permission(role_id, permission_id)
            SELECT DISTINCT ur.role_id, p.id
            FROM automation_library l
            JOIN sys_user u ON u.username COLLATE utf8mb4_general_ci = l.owner COLLATE utf8mb4_general_ci
            JOIN sys_user_role ur ON ur.user_id = u.id
            JOIN sys_permission p ON p.code = 'automation:public:manage'
            """.trimIndent()
        )
        jdbcTemplate.update(
            "INSERT IGNORE INTO sys_config(config_key, config_value, remark) VALUES(?,?,?)",
            marker,
            "1",
            "自动化功能权限细分迁移标记"
        )
    }

    /**
     * 清理已经被拆分替代的旧权限：先给原角色补授拆分后的新权限，再删除旧权限及关联，
     * 避免权限列表里继续出现「查看成本底价」「导入价格与对标价」这类历史节点。
     */
    private fun cleanupObsoletePermissions(jdbcTemplate: JdbcTemplate) {
        val replacements = mapOf(
            "product:list:price-view" to listOf("product:list:cost-view", "product:list:floor-view"),
            "product:price-plan:import" to listOf("product:price-plan:import-price", "product:price-plan:import-benchmark")
        )
        replacements.forEach { (oldCode, newCodes) ->
            newCodes.forEach { newCode ->
                jdbcTemplate.update(
                    """
                    INSERT IGNORE INTO sys_role_permission(role_id, permission_id)
                    SELECT rp.role_id, np.id
                    FROM sys_role_permission rp
                    JOIN sys_permission op ON op.id = rp.permission_id
                    JOIN sys_permission np ON np.code = ?
                    WHERE op.code = ?
                    """.trimIndent(),
                    newCode,
                    oldCode
                )
            }
            jdbcTemplate.update(
                """
                DELETE rp FROM sys_role_permission rp
                JOIN sys_permission op ON op.id = rp.permission_id
                WHERE op.code = ?
                """.trimIndent(),
                oldCode
            )
            jdbcTemplate.update("DELETE FROM sys_permission WHERE code = ?", oldCode)
        }
    }

    /**
     * 原「唯品会销售 / 数据分析」为三级菜单结构，现全部提升到「唯品会销售」下作为二级菜单。
     * 迁移已有库：子页面改挂到 compass，删除空的「数据分析」节点。
     */
    private fun flattenCompassAnalysisMenu(jdbcTemplate: JdbcTemplate) {
        jdbcTemplate.update(
            """
            INSERT IGNORE INTO sys_role_permission(role_id, permission_id)
            SELECT rp.role_id, p.id
            FROM sys_role_permission rp
            JOIN sys_permission old ON old.id = rp.permission_id AND old.code = 'compass:analysis'
            JOIN sys_permission p ON p.code = 'compass'
            """.trimIndent()
        )
        jdbcTemplate.update(
            """
            UPDATE sys_permission child
            JOIN sys_permission analysis ON analysis.code = 'compass:analysis'
            JOIN sys_permission p ON p.code = 'compass'
            SET child.parent_id = p.id
            WHERE child.parent_id = analysis.id
            """.trimIndent()
        )
        jdbcTemplate.update(
            """
            DELETE rp FROM sys_role_permission rp
            JOIN sys_permission p ON p.id = rp.permission_id AND p.code = 'compass:analysis'
            """.trimIndent()
        )
        jdbcTemplate.update("DELETE FROM sys_permission WHERE code = 'compass:analysis'")
    }

    /**
     * 功能级权限上线时的一次性迁移：给已拥有页面菜单权限的角色补授该页面的查询权限，
     * 写操作权限仍需手动授予。用 sys_config 标记，避免每次启动重复补授已撤销的查询权限。
     */
    private fun migrateFunctionViewGrants(jdbcTemplate: JdbcTemplate) {
        val migrated = jdbcTemplate.queryForList(
            "SELECT config_key FROM sys_config WHERE config_key = ?",
            String::class.java,
            "permission.function-level-migrated"
        ).isNotEmpty()
        if (migrated) return

        jdbcTemplate.update(
            """
            INSERT IGNORE INTO sys_role_permission(role_id, permission_id)
            SELECT DISTINCT rp.role_id, child.id
            FROM sys_role_permission rp
            JOIN sys_permission parent_perm ON parent_perm.id = rp.permission_id
            JOIN sys_permission child ON child.parent_id = parent_perm.id
            WHERE parent_perm.type = 1
              AND child.type = 2
              AND child.code LIKE '%:view'
            """.trimIndent()
        )
        jdbcTemplate.update(
            "INSERT IGNORE INTO sys_config(config_key, config_value, remark) VALUES(?,?,?)",
            "permission.function-level-migrated",
            "1",
            "功能级权限上线时的查询权限补授标记"
        )
    }

    private fun ensurePermission(
        jdbcTemplate: JdbcTemplate,
        parentId: Long,
        seed: MenuPermissionSeed
    ): Long {
        val existingId = jdbcTemplate.queryForList(
            "SELECT id FROM sys_permission WHERE code = ?",
            Long::class.java,
            seed.code
        ).firstOrNull()
        if (existingId != null) {
            // 需要同步元信息时（如改名）以代码里的种子为准，避免库里留旧名称
            if (seed.syncMeta) {
                jdbcTemplate.update(
                    "UPDATE sys_permission SET parent_id = ?, name = ?, type = ?, path = ? WHERE id = ?",
                    parentId,
                    seed.name,
                    seed.type,
                    seed.path,
                    existingId
                )
            }
            return existingId
        }

        jdbcTemplate.update(
            "INSERT INTO sys_permission(parent_id, name, code, type, path, status) VALUES (?, ?, ?, ?, ?, 1)",
            parentId,
            seed.name,
            seed.code,
            seed.type,
            seed.path
        )
        return jdbcTemplate.queryForList(
            "SELECT id FROM sys_permission WHERE code = ?",
            Long::class.java,
            seed.code
        ).first()
    }

    private data class MenuPermissionSeed(
        val name: String,
        val code: String,
        val path: String? = null,
        val type: Int = 1,
        /** 已存在时是否用种子覆盖名称/层级/路径（改名、挪层级时用） */
        val syncMeta: Boolean = false,
        val children: List<MenuPermissionSeed> = emptyList()
    )

    private val menuPermissionSeeds = listOf(
        MenuPermissionSeed(
            name = "仪表盘",
            code = "dashboard",
            path = "/dashboard",
            children = listOf(
                MenuPermissionSeed(
                    name = "控制台",
                    code = "dashboard:console",
                    path = "/dashboard/console",
                    children = listOf(
                        MenuPermissionSeed("查询看板", "dashboard:console:view", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "库存看板",
                    code = "dashboard:inventory",
                    path = "/dashboard/inventory",
                    syncMeta = true,
                    children = listOf(
                        MenuPermissionSeed("查询库存看板", "dashboard:inventory:view", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "商品管理",
            code = "product",
            path = "/product",
            children = listOf(
                MenuPermissionSeed(
                    name = "商品列表",
                    code = "product:list",
                    path = "/product/list",
                    children = listOf(
                        MenuPermissionSeed("查询商品", "product:list:view", type = 2),
                        MenuPermissionSeed("新增商品", "product:list:create", type = 2),
                        MenuPermissionSeed("编辑商品", "product:list:edit", type = 2),
                        MenuPermissionSeed("删除商品", "product:list:delete", type = 2),
                        MenuPermissionSeed("导入商品", "product:list:import", type = 2),
                        MenuPermissionSeed("导出商品", "product:list:export", type = 2),
                        MenuPermissionSeed("商品上下架", "product:list:shelf", type = 2),
                        MenuPermissionSeed("发布爱库存", "product:list:publish", type = 2),
                        MenuPermissionSeed("查看成本", "product:list:cost-view", type = 2),
                        MenuPermissionSeed("查看底价", "product:list:floor-view", type = 2),
                        MenuPermissionSeed("编辑成本底价", "product:list:price-import", type = 2, syncMeta = true),
                        MenuPermissionSeed("导出货表", "product:list:offering-export", type = 2),
                        MenuPermissionSeed("计算销售分层", "product:list:tier-calc", type = 2),
                        MenuPermissionSeed("编辑补货信息", "product:list:replenish-edit", type = 2),
                        MenuPermissionSeed("编辑供应商信息", "product:list:supplier-edit", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "清仓计划",
                    code = "product:clearance",
                    path = "/product/clearance",
                    syncMeta = true,
                    children = listOf(
                        MenuPermissionSeed("查询清仓计划", "product:clearance:view", type = 2, syncMeta = true),
                        MenuPermissionSeed("创建清仓计划", "product:clearance:create", type = 2, syncMeta = true),
                        MenuPermissionSeed("编辑清仓计划", "product:clearance:edit", type = 2, syncMeta = true),
                        MenuPermissionSeed("审批清仓款", "product:clearance:approve", type = 2, syncMeta = true),
                        MenuPermissionSeed("撤回清仓提交", "product:clearance:withdraw", type = 2, syncMeta = true),
                        MenuPermissionSeed("推进清仓计划", "product:clearance:start", type = 2, syncMeta = true),
                        MenuPermissionSeed("删除清仓计划", "product:clearance:delete", type = 2, syncMeta = true)
                    )
                ),
                MenuPermissionSeed(
                    name = "唯品会价格体系",
                    code = "product:price-plan",
                    path = "/product/price-plan",
                    syncMeta = true,
                    children = listOf(
                        MenuPermissionSeed("查询价格体系", "product:price-plan:view", type = 2, syncMeta = true),
                        MenuPermissionSeed("调整价格与备注", "product:price-plan:edit", type = 2, syncMeta = true),
                        MenuPermissionSeed("导入价格体系", "product:price-plan:import-price", type = 2, syncMeta = true),
                        MenuPermissionSeed("导入平台对标价", "product:price-plan:import-benchmark", type = 2, syncMeta = true),
                        MenuPermissionSeed("导出报名表与价格体系", "product:price-plan:export", type = 2, syncMeta = true)
                    )
                ),
                MenuPermissionSeed(
                    name = "商品资质",
                    code = "product:qualification",
                    path = "/product/qualification",
                    children = listOf(
                        MenuPermissionSeed("查询资质", "product:qualification:view", type = 2),
                        MenuPermissionSeed("编辑资质", "product:qualification:edit", type = 2),
                        MenuPermissionSeed("删除资质", "product:qualification:delete", type = 2),
                        MenuPermissionSeed("导出资质", "product:qualification:export", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "品牌管理",
                    code = "product:brand",
                    path = "/product/brand",
                    children = listOf(
                        MenuPermissionSeed("查询品牌", "product:brand:view", type = 2),
                        MenuPermissionSeed("编辑品牌", "product:brand:edit", type = 2),
                        MenuPermissionSeed("删除品牌", "product:brand:delete", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "系统管理",
            code = "system",
            path = "/system",
            children = listOf(
                MenuPermissionSeed(
                    name = "用户管理",
                    code = "system:user",
                    path = "/system/user",
                    children = listOf(
                        MenuPermissionSeed("查询用户", "system:user:view", type = 2),
                        MenuPermissionSeed("新增用户", "system:user:create", type = 2),
                        MenuPermissionSeed("编辑用户", "system:user:edit", type = 2),
                        MenuPermissionSeed("删除用户", "system:user:delete", type = 2),
                        MenuPermissionSeed("重置密码", "system:user:reset-password", type = 2),
                        MenuPermissionSeed("分配角色", "system:user:assign-role", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "角色管理",
                    code = "system:role",
                    path = "/system/role",
                    children = listOf(
                        MenuPermissionSeed("查询角色", "system:role:view", type = 2),
                        MenuPermissionSeed("新增角色", "system:role:create", type = 2),
                        MenuPermissionSeed("编辑角色", "system:role:edit", type = 2),
                        MenuPermissionSeed("删除角色", "system:role:delete", type = 2),
                        MenuPermissionSeed("分配权限", "system:role:assign-permission", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "系统配置",
                    code = "system:config",
                    path = "/system/config",
                    children = listOf(
                        MenuPermissionSeed("查看配置", "system:config:view", type = 2),
                        MenuPermissionSeed("修改配置", "system:config:write", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "操作日志",
                    code = "system:operation-log",
                    path = "/system/operation-log",
                    children = listOf(
                        MenuPermissionSeed("查询操作日志", "system:operation-log:view", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "服务监控",
            code = "monitor",
            path = "/monitor",
            children = listOf(
                MenuPermissionSeed(
                    name = "运行监控",
                    code = "monitor:service",
                    path = "/monitor/service",
                    children = listOf(
                        MenuPermissionSeed("查看运行监控", "monitor:service:view", type = 2),
                        MenuPermissionSeed("查看 Redis 键值", "monitor:service:redis", type = 2),
                        MenuPermissionSeed("查询与下载日志", "monitor:service:log", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "订单管理",
            code = "order",
            path = "/order",
            children = listOf(
                MenuPermissionSeed(
                    name = "订单列表",
                    code = "order:list",
                    path = "/order/list",
                    children = listOf(
                        MenuPermissionSeed("查询订单", "order:list:view", type = 2),
                        MenuPermissionSeed("收银开单", "order:list:create", type = 2),
                        MenuPermissionSeed("订单发货", "order:list:ship", type = 2),
                        MenuPermissionSeed("关闭订单", "order:list:close", type = 2),
                        MenuPermissionSeed("订单备注", "order:list:remark", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "爱库存订单",
                    code = "order:aikucun",
                    path = "/order/aikucun",
                    children = listOf(
                        MenuPermissionSeed("查询爱库存订单", "order:aikucun:view", type = 2),
                        MenuPermissionSeed("同步爱库存订单", "order:aikucun:sync", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "聚水潭订单",
                    code = "order:jst",
                    path = "/order/jst",
                    children = listOf(
                        MenuPermissionSeed("查询聚水潭订单", "order:jst:view", type = 2),
                        MenuPermissionSeed("导入聚水潭订单", "order:jst:import", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "爱库存销售",
            code = "aikucun-sales",
            path = "/aikucun-sales",
            children = listOf(
                MenuPermissionSeed(
                    name = "销售总览",
                    code = "aikucun-sales:overview",
                    path = "/aikucun-sales/overview",
                    children = listOf(
                        MenuPermissionSeed("查询销售总览", "aikucun-sales:overview:view", type = 2),
                        MenuPermissionSeed("导出销售总览", "aikucun-sales:overview:export", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "销售品类分析",
                    code = "aikucun-sales:category",
                    path = "/aikucun-sales/category",
                    children = listOf(
                        MenuPermissionSeed("查询销售品类分析", "aikucun-sales:category:view", type = 2),
                        MenuPermissionSeed("导出销售品类分析", "aikucun-sales:category:export", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "销售地域分析",
                    code = "aikucun-sales:region",
                    path = "/aikucun-sales/region",
                    children = listOf(
                        MenuPermissionSeed("查询销售地域分析", "aikucun-sales:region:view", type = 2),
                        MenuPermissionSeed("导出销售地域分析", "aikucun-sales:region:export", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "销售单品分析",
                    code = "aikucun-sales:product",
                    path = "/aikucun-sales/product",
                    children = listOf(
                        MenuPermissionSeed("查询销售单品分析", "aikucun-sales:product:view", type = 2),
                        MenuPermissionSeed("导出销售单品分析", "aikucun-sales:product:export", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "唯品会销售",
            code = "compass",
            path = "/compass",
            syncMeta = true,
            children = listOf(
                MenuPermissionSeed(
                    name = "货号销售明细",
                    code = "compass:sales",
                    path = "/compass/sales",
                    children = listOf(
                        MenuPermissionSeed("查询销售明细", "compass:sales:view", type = 2),
                        MenuPermissionSeed("导入销售数据", "compass:sales:import", type = 2),
                        MenuPermissionSeed("查询站外销售", "compass:sales:external:view", type = 2),
                        MenuPermissionSeed("导入站外销售", "compass:sales:external:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "活动计划",
                    code = "compass:activity-plan",
                    path = "/compass/activity-plan",
                    children = listOf(
                        MenuPermissionSeed("查询活动计划", "compass:activity-plan:view", type = 2),
                        MenuPermissionSeed("新增活动计划", "compass:activity-plan:create", type = 2),
                        MenuPermissionSeed("编辑活动计划", "compass:activity-plan:edit", type = 2),
                        MenuPermissionSeed("删除活动计划", "compass:activity-plan:delete", type = 2),
                        MenuPermissionSeed("导入活动计划", "compass:activity-plan:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "款号前缀分仓",
                    code = "compass:warehouse-prefix",
                    path = "/compass/warehouse-prefix",
                    children = listOf(
                        MenuPermissionSeed("查询分仓配置", "compass:warehouse-prefix:view", type = 2),
                        MenuPermissionSeed("新增分仓配置", "compass:warehouse-prefix:create", type = 2),
                        MenuPermissionSeed("编辑分仓配置", "compass:warehouse-prefix:edit", type = 2),
                        MenuPermissionSeed("删除分仓配置", "compass:warehouse-prefix:delete", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "款式批量监控",
                    code = "compass:style-monitor",
                    path = "/compass/style-monitor",
                    children = listOf(
                        MenuPermissionSeed("查询监控款式", "compass:style-monitor:view", type = 2),
                        MenuPermissionSeed("新增监控", "compass:style-monitor:create", type = 2),
                        MenuPermissionSeed("编辑监控", "compass:style-monitor:edit", type = 2),
                        MenuPermissionSeed("删除监控", "compass:style-monitor:delete", type = 2),
                        MenuPermissionSeed("导出监控", "compass:style-monitor:export", type = 2)
                    )
                ),
                MenuPermissionSeed(
                            "销售数据总览",
                            "compass:analysis:overview",
                            "/compass/analysis/overview",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:overview:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:overview:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "销售三级品类分析",
                            "compass:analysis:category",
                            "/compass/analysis/category",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:category:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:category:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "第三方渠道分析",
                            "compass:analysis:channel",
                            "/compass/analysis/channel",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:channel:view", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "新品动销率分析",
                            "compass:analysis:new-product",
                            "/compass/analysis/new-product",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:new-product:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:new-product:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "单品分析",
                            "compass:analysis:product",
                            "/compass/analysis/product",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:product:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:product:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "各仓在线款数分析",
                            "compass:analysis:warehouse-online",
                            "/compass/analysis/warehouse-online",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:warehouse-online:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:warehouse-online:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "各仓销售对比时间轴",
                            "compass:analysis:warehouse-timeline",
                            "/compass/analysis/warehouse-timeline",
                            children = listOf(
                                MenuPermissionSeed(
                                    "查询分析",
                                    "compass:analysis:warehouse-timeline:view",
                                    type = 2
                                ),
                                MenuPermissionSeed(
                                    "导出分析",
                                    "compass:analysis:warehouse-timeline:export",
                                    type = 2
                                )
                            )
                        ),
                        MenuPermissionSeed(
                            "货号销售对比",
                            "compass:analysis:osn-compare",
                            "/compass/analysis/osn-compare",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:osn-compare:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:osn-compare:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "拒退分析",
                            "compass:analysis:reject-return",
                            "/compass/analysis/reject-return",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:reject-return:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:reject-return:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "天气销售分析",
                            "compass:analysis:weather",
                            "/compass/analysis/weather",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:weather:view", type = 2),
                                MenuPermissionSeed("导出分析", "compass:analysis:weather:export", type = 2)
                            )
                        ),
                        MenuPermissionSeed(
                            "活动计划甘特图",
                            "compass:analysis:activity-gantt",
                            "/compass/analysis/activity-gantt",
                            children = listOf(
                                MenuPermissionSeed(
                                    "查询甘特图",
                                    "compass:analysis:activity-gantt:view",
                                    type = 2
                                ),
                                MenuPermissionSeed(
                                    "导出甘特图",
                                    "compass:analysis:activity-gantt:export",
                                    type = 2
                                )
                            )
                        ),
                        MenuPermissionSeed(
                            "供应商销售分析",
                            "compass:analysis:supplier",
                            "/compass/analysis/supplier",
                            children = listOf(
                                MenuPermissionSeed("查询分析", "compass:analysis:supplier:view", type = 2)
                            )
                        )
            )
        ),
        MenuPermissionSeed(
            name = "线下业务对账",
            code = "offline-recon",
            path = "/offline-recon",
            children = listOf(
                MenuPermissionSeed(
                    name = "对账总览",
                    code = "offline-recon:overview",
                    path = "/offline-recon/overview",
                    children = listOf(
                        MenuPermissionSeed("查询对账总览", "offline-recon:overview:view", type = 2),
                        MenuPermissionSeed("导入对账数据", "offline-recon:overview:import", type = 2),
                        MenuPermissionSeed("删除对账批次", "offline-recon:overview:delete", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "对账明细",
                    code = "offline-recon:detail",
                    path = "/offline-recon/detail",
                    children = listOf(
                        MenuPermissionSeed("查询对账明细", "offline-recon:detail:view", type = 2),
                        MenuPermissionSeed("导出对账明细", "offline-recon:detail:export", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "门店提成",
                    code = "offline-recon:commission",
                    path = "/offline-recon/commission",
                    children = listOf(
                        MenuPermissionSeed("查询门店提成", "offline-recon:commission:view", type = 2),
                        MenuPermissionSeed("编辑门店提成", "offline-recon:commission:edit", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "库存管理",
            code = "inventory",
            path = "/inventory",
            children = listOf(
                MenuPermissionSeed(
                    name = "箱及仓位库存",
                    code = "inventory:box-stock",
                    path = "/inventory/box-stock",
                    children = listOf(
                        MenuPermissionSeed("查询箱及仓位库存", "inventory:box-stock:view", type = 2),
                        MenuPermissionSeed("导入箱及仓位库存", "inventory:box-stock:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "云仓库存",
                    code = "inventory:cloud-stock",
                    path = "/inventory/cloud-stock",
                    children = listOf(
                        MenuPermissionSeed("查询云仓库存", "inventory:cloud-stock:view", type = 2),
                        MenuPermissionSeed("导入云仓库存", "inventory:cloud-stock:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "断货预估",
                    code = "inventory:stockout-forecast",
                    path = "/inventory/stockout-forecast",
                    children = listOf(
                        MenuPermissionSeed("查询断货预估", "inventory:stockout-forecast:view", type = 2),
                        MenuPermissionSeed("授权金山文档", "inventory:stockout-forecast:wps-auth", type = 2),
                        MenuPermissionSeed("配置补货文档", "inventory:stockout-forecast:wps-doc", type = 2),
                        MenuPermissionSeed("导入补货在途", "inventory:stockout-forecast:wps-import", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "电商数据",
            code = "ecommerce",
            path = "/ecommerce",
            children = listOf(
                MenuPermissionSeed(
                    name = "天猫日销数据",
                    code = "ecommerce:tmall-daily",
                    path = "/ecommerce/tmall-daily",
                    children = listOf(
                        MenuPermissionSeed("查询天猫日销", "ecommerce:tmall-daily:view", type = 2),
                        MenuPermissionSeed("新增天猫日销", "ecommerce:tmall-daily:create", type = 2),
                        MenuPermissionSeed("编辑天猫日销", "ecommerce:tmall-daily:edit", type = 2),
                        MenuPermissionSeed("导入天猫日销", "ecommerce:tmall-daily:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "拼多多日销数据",
                    code = "ecommerce:pdd-daily",
                    path = "/ecommerce/pdd-daily",
                    children = listOf(
                        MenuPermissionSeed("查询拼多多日销", "ecommerce:pdd-daily:view", type = 2),
                        MenuPermissionSeed("新增拼多多日销", "ecommerce:pdd-daily:create", type = 2),
                        MenuPermissionSeed("编辑拼多多日销", "ecommerce:pdd-daily:edit", type = 2),
                        MenuPermissionSeed("导入拼多多日销", "ecommerce:pdd-daily:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "平台销售对比时间轴",
                    code = "ecommerce:platform-timeline",
                    path = "/ecommerce/platform-timeline",
                    children = listOf(
                        MenuPermissionSeed("查询平台时间轴", "ecommerce:platform-timeline:view", type = 2),
                        MenuPermissionSeed("导出平台时间轴", "ecommerce:platform-timeline:export", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "店铺管理",
                    code = "ecommerce:shop-edit",
                    path = "/ecommerce/shop-edit",
                    children = listOf(
                        MenuPermissionSeed("查询店铺", "ecommerce:shop-edit:view", type = 2),
                        MenuPermissionSeed("新增店铺", "ecommerce:shop-edit:create", type = 2),
                        MenuPermissionSeed("编辑店铺", "ecommerce:shop-edit:edit", type = 2),
                        MenuPermissionSeed("删除店铺", "ecommerce:shop-edit:delete", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "其他平台店铺日销",
                    code = "ecommerce:shop-daily",
                    path = "/ecommerce/shop-daily",
                    children = listOf(
                        MenuPermissionSeed("查询店铺日销", "ecommerce:shop-daily:view", type = 2),
                        MenuPermissionSeed("新增店铺日销", "ecommerce:shop-daily:create", type = 2),
                        MenuPermissionSeed("编辑店铺日销", "ecommerce:shop-daily:edit", type = 2),
                        MenuPermissionSeed("删除店铺日销", "ecommerce:shop-daily:delete", type = 2),
                        MenuPermissionSeed("导入店铺日销", "ecommerce:shop-daily:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "店铺年度目标",
                    code = "ecommerce:shop-year-target",
                    path = "/ecommerce/shop-year-target",
                    children = listOf(
                        MenuPermissionSeed("查询年度目标", "ecommerce:shop-year-target:view", type = 2),
                        MenuPermissionSeed("编辑年度目标", "ecommerce:shop-year-target:edit", type = 2),
                        MenuPermissionSeed("导入年度目标", "ecommerce:shop-year-target:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "店铺月度目标",
                    code = "ecommerce:shop-target",
                    path = "/ecommerce/shop-target",
                    children = listOf(
                        MenuPermissionSeed("查询月度目标", "ecommerce:shop-target:view", type = 2),
                        MenuPermissionSeed("编辑月度目标", "ecommerce:shop-target:edit", type = 2),
                        MenuPermissionSeed("导入月度目标", "ecommerce:shop-target:import", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "电商日报表",
                    code = "ecommerce:daily-report",
                    path = "/ecommerce/daily-report",
                    children = listOf(
                        MenuPermissionSeed("查询日报表", "ecommerce:daily-report:view", type = 2),
                        MenuPermissionSeed("编辑日报数据", "ecommerce:daily-report:edit", type = 2),
                        MenuPermissionSeed("导出日报表", "ecommerce:daily-report:export", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "自动化流程",
            code = "automation",
            path = "/automation",
            children = listOf(
                MenuPermissionSeed(
                    name = "脚本库",
                    code = "automation:script",
                    path = "/automation/script",
                    children = listOf(
                        MenuPermissionSeed("查看脚本", "automation:script:view", type = 2),
                        MenuPermissionSeed("管理脚本", "automation:script:manage", type = 2),
                        MenuPermissionSeed("运行脚本", "automation:script:run", type = 2),
                        MenuPermissionSeed("分享脚本", "automation:script:share", type = 2),
                        MenuPermissionSeed("删除脚本", "automation:script:delete", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "定时任务",
                    code = "automation:schedule",
                    path = "/automation/schedule",
                    children = listOf(
                        MenuPermissionSeed("查看定时任务", "automation:schedule:view", type = 2),
                        MenuPermissionSeed("管理定时任务", "automation:schedule:manage", type = 2),
                        MenuPermissionSeed("立即执行定时任务", "automation:schedule:run", type = 2),
                        MenuPermissionSeed("启停定时任务", "automation:schedule:toggle", type = 2),
                        MenuPermissionSeed("分享定时任务", "automation:schedule:share", type = 2),
                        MenuPermissionSeed("删除定时任务", "automation:schedule:delete", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "公共脚本库",
                    code = "automation:public",
                    path = "/automation/public",
                    children = listOf(
                        MenuPermissionSeed("查看公共脚本", "automation:public:view", type = 2),
                        MenuPermissionSeed("复制公共脚本", "automation:public:copy", type = 2),
                        MenuPermissionSeed("管理公共脚本库", "automation:public:manage", type = 2)
                    )
                ),
                MenuPermissionSeed(
                    name = "运行记录",
                    code = "automation:log",
                    path = "/automation/log",
                    children = listOf(
                        MenuPermissionSeed("查看运行记录", "automation:log:view", type = 2)
                    )
                )
            )
        ),
        MenuPermissionSeed(
            name = "AI 助手",
            code = "ai:chat",
            path = "/ai/chat"
        )
    )

}
