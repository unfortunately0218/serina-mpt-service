package com.soofashion.mpts.module.compass.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.compass.dao.WarehousePrefixConfigMapper
import com.soofashion.mpts.module.compass.dto.WarehousePrefixRule
import com.soofashion.mpts.module.compass.entity.WarehousePrefixConfigEntity
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock

/**
 * 罗盘分析预聚合表：维护与重建。
 *
 * 原始明细百万级后，全年区间聚合无法在 2 秒内完成，因此按可复用维度预聚合：
 * - compass_daily_summary：日 × 仓库 × 三级分类（全部指标）
 * - compass_price_band_summary：日 × 仓库 × 价格段
 * - compass_active_msn_day：日 × 仓库 × 分类 × 动销货号/款号
 * - compass_msn_summary：货号首末统计日与基础信息
 *
 * 重建采用影子表 + RENAME 原子切换，重建期间分析接口继续读取旧快照；
 * 首次部署尚未构建完成时由分析服务回退原始明细查询。
 */
@Service
class CompassSummaryService(
    private val jdbcTemplate: JdbcTemplate,
    private val warehousePrefixMapper: WarehousePrefixConfigMapper
) {

    companion object {
        private val log = LoggerFactory.getLogger(CompassSummaryService::class.java)
        private const val UNCONFIGURED = "未配置"
        private const val NO_MATCH_PREFIX = "@@NO_PREFIX_CONFIGURED@@"
        /** 站外销售并入唯品主仓，分析口径不再单列站外仓库 */
        const val VIP_EXTERNAL_WAREHOUSE = "主仓"

        private val TABLE_DDL = linkedMapOf(
            "compass_daily_summary" to """
                CREATE TABLE IF NOT EXISTS compass_daily_summary (
                    stat_date date NOT NULL,
                    warehouse varchar(64) NOT NULL,
                    category_name varchar(128) NOT NULL,
                    sales_qty bigint NOT NULL DEFAULT 0,
                    sales_amount decimal(20,2) NOT NULL DEFAULT 0,
                    exposure_uv bigint NOT NULL DEFAULT 0,
                    detail_uv bigint NOT NULL DEFAULT 0,
                    favorite_count bigint NOT NULL DEFAULT 0,
                    cart_uv bigint NOT NULL DEFAULT 0,
                    customer_count bigint NOT NULL DEFAULT 0,
                    brand_new_customer_count bigint NOT NULL DEFAULT 0,
                    PRIMARY KEY (stat_date, warehouse, category_name),
                    KEY idx_wh_date (warehouse, stat_date)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘日汇总（仓库+三级分类）'
            """.trimIndent(),
            "compass_price_band_summary" to """
                CREATE TABLE IF NOT EXISTS compass_price_band_summary (
                    stat_date date NOT NULL,
                    warehouse varchar(64) NOT NULL,
                    price_band varchar(16) NOT NULL,
                    sales_qty bigint NOT NULL DEFAULT 0,
                    sales_amount decimal(20,2) NOT NULL DEFAULT 0,
                    PRIMARY KEY (stat_date, warehouse, price_band)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘价格段日汇总'
            """.trimIndent(),
            "compass_active_msn_day" to """
                CREATE TABLE IF NOT EXISTS compass_active_msn_day (
                    stat_date date NOT NULL,
                    warehouse varchar(64) NOT NULL,
                    category_name varchar(128) NOT NULL,
                    msn varchar(64) NOT NULL,
                    osn varchar(64) NOT NULL,
                    PRIMARY KEY (stat_date, warehouse, category_name, msn, osn)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘日动销货号（销量>0）'
            """.trimIndent(),
            "compass_msn_summary" to """
                CREATE TABLE IF NOT EXISTS compass_msn_summary (
                    msn varchar(64) NOT NULL,
                    osn varchar(64) NOT NULL,
                    warehouse varchar(64) NOT NULL,
                    category_name varchar(128) NOT NULL,
                    product_name varchar(255) DEFAULT NULL,
                    image_url varchar(512) DEFAULT NULL,
                    first_date date NOT NULL,
                    last_date date NOT NULL,
                    PRIMARY KEY (msn),
                    KEY idx_wh_first (warehouse, first_date),
                    KEY idx_first (first_date)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘货号首末统计日'
            """.trimIndent(),
            "compass_msn_sales_daily" to """
                CREATE TABLE IF NOT EXISTS compass_msn_sales_daily (
                    stat_date date NOT NULL,
                    warehouse varchar(64) NOT NULL,
                    msn varchar(64) NOT NULL,
                    osn varchar(64) NOT NULL,
                    sales_qty bigint NOT NULL DEFAULT 0,
                    sales_amount decimal(20,2) NOT NULL DEFAULT 0,
                    exposure_uv bigint NOT NULL DEFAULT 0,
                    detail_uv bigint NOT NULL DEFAULT 0,
                    favorite_count bigint NOT NULL DEFAULT 0,
                    cart_uv bigint NOT NULL DEFAULT 0,
                    customer_count bigint NOT NULL DEFAULT 0,
                    PRIMARY KEY (stat_date, warehouse, msn, osn),
                    KEY idx_wh_date (warehouse, stat_date)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘日×仓×货号汇总'
            """.trimIndent()
        )

        /** 货号 → 供应商映射（供应商维护在款号上，经 product_sku 展开到货号） */
        private val MSN_SUPPLIER_DDL = """
            CREATE TABLE IF NOT EXISTS compass_msn_supplier (
                msn varchar(64) NOT NULL,
                supplier varchar(128) DEFAULT NULL,
                PRIMARY KEY (msn)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='货号供应商映射'
        """.trimIndent()

        /** 首次上架时间来自导入，不参与汇总重建（不是影子表） */
        private val SHELF_DDL = """
            CREATE TABLE IF NOT EXISTS compass_msn_shelf (
                msn varchar(64) NOT NULL,
                first_shelf_time datetime NOT NULL,
                batch_no varchar(48) NOT NULL DEFAULT '',
                updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                PRIMARY KEY (msn),
                KEY idx_first_shelf (first_shelf_time)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘货号首次上架时间'
        """.trimIndent()
    }

    @Volatile
    private var ready = false

    /** 货号级日汇总是否已构建完成；未完成时供应商分析回退明细查询 */
    @Volatile
    private var msnDailyReady = false

    private val dataVersionCounter = java.util.concurrent.atomic.AtomicLong(0)

    private val pending = AtomicBoolean(false)
    private val building = AtomicBoolean(false)

    /** 重建互斥锁：内部调度与 MQ 后置任务可能同时触发 */
    private val rebuildLock = java.util.concurrent.locks.ReentrantLock()

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "compass-summary-builder").apply { isDaemon = true }
    }

    @PreDestroy
    fun shutdown() {
        executor.shutdownNow()
    }

    fun isReady(): Boolean = ready

    fun isMsnDailyReady(): Boolean = msnDailyReady

    /** 汇总/映射版本号：每次重建或映射刷新递增，用于让分析侧缓存失效 */
    fun dataVersion(): Long = dataVersionCounter.get()

    /** 启动时建表并判断是否需要首次构建；不阻塞应用启动。 */
    fun initialize() {
        try {
            if (!tableExists("compass_sku_sales")) {
                log.warn("compass_sku_sales 不存在，跳过罗盘汇总表初始化")
                return
            }
            ensureSchema()
            val summaryDate = maxStatDate("compass_daily_summary")
            val detailDate = maxStatDate("compass_sku_sales")
            ready = summaryDate != null
            val msnDailyDate = runCatching { maxStatDate("compass_msn_sales_daily") }.getOrNull()
            msnDailyReady = msnDailyDate != null && (detailDate == null || !msnDailyDate.isBefore(detailDate))
            runCatching { refreshSupplierMapping() }
                .onFailure { log.warn("货号供应商映射刷新失败：{}", it.message) }
            if (summaryDate == null) {
                log.info("罗盘汇总表为空，开始后台构建")
                rebuildAsync()
            } else if (detailDate != null && summaryDate.isBefore(detailDate)) {
                // 重建失败会保留旧快照，重启后必须按明细最新日期补建，否则分析页一直滞后
                log.warn("罗盘汇总表落后于明细（{} < {}），开始后台重建", summaryDate, detailDate)
                rebuildAsync()
            } else if (!msnDailyReady) {
                // 新增的货号级汇总表尚未构建（或落后于明细），后台补建；期间供应商分析回退明细
                log.info("货号级汇总表待构建（{} < {}），开始后台重建", msnDailyDate, detailDate)
                rebuildAsync()
            } else if (hasLegacyExternalWarehouse()) {
                // 站外销售已并入唯品主仓，旧快照中的独立「唯品会站外」需要重建合并
                log.info("检测到旧版站外仓库汇总，开始后台重建并合并到唯品主仓")
                rebuildAsync()
            } else {
                log.info("罗盘汇总表已就绪")
            }
        } catch (e: Exception) {
            log.error("罗盘汇总表初始化失败，分析接口暂回退明细表查询: {}", e.message)
        }
    }

    /** 旧版汇总把站外销售单列为「唯品会站外」仓库，检测后触发一次重建合并。 */
    private fun hasLegacyExternalWarehouse(): Boolean = runCatching {
        val count = jdbcTemplate.queryForObject(
            "SELECT COUNT(1) FROM compass_daily_summary WHERE warehouse = ?",
            Long::class.java,
            "唯品会站外"
        ) ?: 0L
        count > 0L
    }.getOrDefault(false)

    /** 数据或分仓规则变化后触发重建；构建中再触发会追加一轮，避免丢失最新数据。 */
    fun rebuildAsync() {
        pending.set(true)
        schedule()
    }

    private fun schedule() {
        if (!building.compareAndSet(false, true)) return
        executor.execute {
            try {
                while (pending.getAndSet(false)) {
                    runCatching { rebuild() }
                }
            } finally {
                building.set(false)
                if (pending.get()) schedule()
            }
        }
    }

    /**
     * 同步重建（MQ 后置任务调用）：与内部调度共用一把锁，避免重复构建互相覆盖影子表。
     */
    fun rebuild() {
        rebuildLock.withLock { doRebuild() }
    }
    private fun doRebuild() {
        val started = System.currentTimeMillis()
        val rules = loadRules()
        try {
            ensureSchema()
            ensureShadowTables()
            dropSwapTables()
            TABLE_DDL.keys.forEach { jdbcTemplate.execute("TRUNCATE TABLE ${it}_build") }
            runCatching { refreshSupplierMapping() }
                .onFailure { log.warn("货号供应商映射刷新失败：{}", it.message) }
            val args = warehouseArgs(rules).toTypedArray()
            jdbcTemplate.update(buildDailySql(rules), *args)
            jdbcTemplate.update(buildPriceBandSql(rules), *args)
            jdbcTemplate.update(buildActiveSql(rules), *args)
            jdbcTemplate.update(buildMsnSql(rules), *args)
            jdbcTemplate.update(buildMsnDailySql(rules), *args)
            swapTables()
            dataVersionCounter.incrementAndGet()
            ready = true
            msnDailyReady = true
            log.info("罗盘汇总表重建完成，耗时 {}ms", System.currentTimeMillis() - started)
        } catch (e: Exception) {
            log.error("罗盘汇总表重建失败，分析接口回退明细查询: {}", e.message, e)
            ready = false
            msnDailyReady = false
            runCatching { dropSwapTables() }
            throw e
        }
    }

    private fun ensureSchema() {
        TABLE_DDL.values.forEach { jdbcTemplate.execute(it) }
        jdbcTemplate.execute(SHELF_DDL)
        jdbcTemplate.execute(MSN_SUPPLIER_DDL)
        jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS compass_msn_supplier_build LIKE compass_msn_supplier")
    }

    private val supplierMappingLock = Any()

    /**
     * 重建货号→供应商映射（供应商维护在款号 product.supplier 上，按 product_sku 展开到货号）。
     * 构建影子表后原子切换，页面读取期间不会看到空表。
     */
    fun refreshSupplierMapping() {
        synchronized(supplierMappingLock) {
            jdbcTemplate.execute(MSN_SUPPLIER_DDL)
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS compass_msn_supplier_build LIKE compass_msn_supplier")
            jdbcTemplate.execute("TRUNCATE TABLE compass_msn_supplier_build")
            jdbcTemplate.update(
                """
                INSERT INTO compass_msn_supplier_build (msn, supplier)
                SELECT msn, MAX(supplier) FROM (
                    SELECT k.msn AS msn, NULLIF(TRIM(p.supplier), '') AS supplier
                    FROM product_sku k
                    JOIN product p ON CONVERT(p.osn USING utf8mb4) = CONVERT(k.osn USING utf8mb4)
                    WHERE k.msn IS NOT NULL AND k.msn != ''
                    UNION ALL
                    SELECT p.msn AS msn, NULLIF(TRIM(p.supplier), '') AS supplier
                    FROM product p
                    WHERE p.msn IS NOT NULL AND p.msn != ''
                ) x
                GROUP BY msn
                """.trimIndent()
            )
            jdbcTemplate.execute(
                "RENAME TABLE compass_msn_supplier TO compass_msn_supplier_swap, " +
                    "compass_msn_supplier_build TO compass_msn_supplier, " +
                    "compass_msn_supplier_swap TO compass_msn_supplier_build"
            )
            dataVersionCounter.incrementAndGet()
        }
    }

    /** 商品资料供应商变更后异步刷新映射，避免阻塞保存接口。 */
    fun refreshSupplierMappingAsync() {
        executor.execute {
            runCatching { refreshSupplierMapping() }
                .onFailure { log.warn("货号供应商映射异步刷新失败：{}", it.message) }
        }
    }

    private fun ensureShadowTables() {
        TABLE_DDL.keys.forEach {
            jdbcTemplate.execute("CREATE TABLE IF NOT EXISTS ${it}_build LIKE $it")
        }
    }

    private fun dropSwapTables() {
        TABLE_DDL.keys.forEach { jdbcTemplate.execute("DROP TABLE IF EXISTS ${it}_swap") }
    }

    private fun swapTables() {
        val renames = TABLE_DDL.keys.joinToString(", ") {
            "$it TO ${it}_swap, ${it}_build TO $it, ${it}_swap TO ${it}_build"
        }
        jdbcTemplate.execute("RENAME TABLE $renames")
    }

    private fun tableExists(table: String): Boolean {
        val count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?",
            Long::class.java,
            table
        ) ?: 0L
        return count > 0
    }

    private fun maxStatDate(table: String): LocalDate? =
        jdbcTemplate.query("SELECT MAX(stat_date) FROM $table") { rs, _ ->
            rs.getObject(1, LocalDate::class.java)
        }.firstOrNull()

    private fun loadRules(): List<WarehousePrefixRule> {
        val rules = warehousePrefixMapper.selectList(QueryWrapper<WarehousePrefixConfigEntity>())
            .map { WarehousePrefixRule(it.prefix.trim(), it.warehouseName.trim()) }
            .filter { it.prefix.isNotEmpty() && it.groupName.isNotEmpty() }
            .distinctBy { it.prefix }
            .sortedByDescending { it.prefix.length }
        return rules.ifEmpty { listOf(WarehousePrefixRule(NO_MATCH_PREFIX, UNCONFIGURED)) }
    }

    /** 最长前缀优先：CASE 分支顺序与规则顺序一致。 */
    private fun warehouseCase(column: String, rules: List<WarehousePrefixRule>): String =
        "(CASE " + rules.joinToString(" ") { "WHEN $column LIKE ? THEN ?" } +
            " ELSE '$UNCONFIGURED' END)"

    private fun warehouseArgs(rules: List<WarehousePrefixRule>): List<Any> =
        rules.flatMap { listOf<Any>(it.prefix + "%", it.groupName) }

    private fun buildDailySql(rules: List<WarehousePrefixRule>): String = """
        INSERT INTO compass_daily_summary_build
        SELECT stat_date, warehouse, category_name,
               SUM(sales_qty), SUM(sales_amount), SUM(exposure_uv), SUM(detail_uv),
               SUM(favorite_count), SUM(cart_uv), SUM(customer_count), SUM(brand_new_customer_count)
        FROM (
            SELECT stat_date,
                   ${warehouseCase("msn", rules)} AS warehouse,
                   COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS category_name,
                   sales_qty, sales_amount, exposure_uv, detail_uv,
                   favorite_count, cart_uv, customer_count, brand_new_customer_count
            FROM compass_sku_sales
            WHERE msn IS NOT NULL AND msn != ''
            UNION ALL
            SELECT stat_date,
                   '$VIP_EXTERNAL_WAREHOUSE' AS warehouse,
                   COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS category_name,
                   sales_qty, sales_amount, 0 AS exposure_uv, 0 AS detail_uv,
                   0 AS favorite_count, 0 AS cart_uv, customer_count, 0 AS brand_new_customer_count
            FROM vip_external_sales_detail
            WHERE msn IS NOT NULL AND msn != ''
        ) t
        GROUP BY stat_date, warehouse, category_name
    """.trimIndent()

    private fun buildPriceBandSql(rules: List<WarehousePrefixRule>): String = """
        INSERT INTO compass_price_band_summary_build
        SELECT stat_date, warehouse, price_band, SUM(sales_qty), SUM(sales_amount)
        FROM (
            SELECT stat_date,
                   ${warehouseCase("msn", rules)} AS warehouse,
                   CASE
                       WHEN sales_amount / sales_qty < 100 THEN '0-99'
                       WHEN sales_amount / sales_qty < 200 THEN '100-199'
                       WHEN sales_amount / sales_qty < 300 THEN '200-299'
                       WHEN sales_amount / sales_qty < 500 THEN '300-499'
                       WHEN sales_amount / sales_qty < 800 THEN '500-799'
                       WHEN sales_amount / sales_qty < 1000 THEN '800-999'
                       ELSE '1000+'
                   END AS price_band,
                   sales_qty, sales_amount
            FROM compass_sku_sales
            WHERE msn IS NOT NULL AND msn != '' AND sales_qty > 0
            UNION ALL
            SELECT stat_date,
                   '$VIP_EXTERNAL_WAREHOUSE' AS warehouse,
                   CASE
                       WHEN sales_amount / sales_qty < 100 THEN '0-99'
                       WHEN sales_amount / sales_qty < 200 THEN '100-199'
                       WHEN sales_amount / sales_qty < 300 THEN '200-299'
                       WHEN sales_amount / sales_qty < 500 THEN '300-499'
                       WHEN sales_amount / sales_qty < 800 THEN '500-799'
                       WHEN sales_amount / sales_qty < 1000 THEN '800-999'
                       ELSE '1000+'
                   END AS price_band,
                   sales_qty, sales_amount
            FROM vip_external_sales_detail
            WHERE msn IS NOT NULL AND msn != '' AND sales_qty > 0
        ) t
        GROUP BY stat_date, warehouse, price_band
    """.trimIndent()

    private fun buildActiveSql(rules: List<WarehousePrefixRule>): String = """
        INSERT INTO compass_active_msn_day_build
        SELECT DISTINCT stat_date, warehouse, category_name, msn, osn
        FROM (
            SELECT stat_date,
                   ${warehouseCase("msn", rules)} AS warehouse,
                   COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS category_name,
                   msn, osn
            FROM compass_sku_sales
            WHERE msn IS NOT NULL AND msn != ''
              AND osn IS NOT NULL AND osn != ''
              AND sales_qty > 0
            UNION ALL
            SELECT stat_date,
                   '$VIP_EXTERNAL_WAREHOUSE' AS warehouse,
                   COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS category_name,
                   msn, '' AS osn
            FROM vip_external_sales_detail
            WHERE msn IS NOT NULL AND msn != ''
              AND sales_qty > 0
        ) t
    """.trimIndent()

    /**
     * 同一货号在同一天可能有多条商品明细（不同商品 ID），首日去重后只保留一条，
     * 否则主键冲突会让整轮重建失败、汇总表停留在旧快照。
     */
    private fun buildMsnSql(rules: List<WarehousePrefixRule>): String = """
        INSERT INTO compass_msn_summary_build
        SELECT msn, osn, warehouse, category_name, product_name, image_url, first_date, last_date
        FROM (
            SELECT s.msn, COALESCE(s.osn, '') AS osn, ${warehouseCase("s.msn", rules)} AS warehouse,
                   COALESCE(NULLIF(TRIM(s.category_name), ''), '未分类') AS category_name,
                   s.product_name, s.image_url,
                   COALESCE(sh.first_shelf_date, s.stat_date) AS first_date, x.last_date,
                   ROW_NUMBER() OVER (PARTITION BY s.msn ORDER BY s.product_id, s.id) AS rn
            FROM compass_sku_sales s
            JOIN (
                SELECT msn, MIN(stat_date) AS first_date, MAX(stat_date) AS last_date
                FROM compass_sku_sales
                WHERE msn IS NOT NULL AND msn != ''
                GROUP BY msn
            ) x ON x.msn = s.msn AND x.first_date = s.stat_date
            LEFT JOIN (
                SELECT msn, DATE(MIN(first_shelf_time)) AS first_shelf_date
                FROM compass_msn_shelf
                GROUP BY msn
            ) sh ON sh.msn = s.msn
            WHERE s.msn IS NOT NULL AND s.msn != ''
            UNION ALL
            -- 仅站外有销售的货号补入汇总，已存在于罗盘明细的货号不重复写入（主键 msn）
            SELECT e.msn, '' AS osn, '$VIP_EXTERNAL_WAREHOUSE' AS warehouse,
                   COALESCE(NULLIF(TRIM(e.category_name), ''), '未分类') AS category_name,
                   e.product_name, NULL AS image_url,
                   e.stat_date AS first_date, x.last_date,
                   ROW_NUMBER() OVER (PARTITION BY e.msn ORDER BY e.id) AS rn
            FROM vip_external_sales_detail e
            JOIN (
                SELECT msn, MIN(stat_date) AS first_date, MAX(stat_date) AS last_date
                FROM vip_external_sales_detail
                WHERE msn IS NOT NULL AND msn != ''
                GROUP BY msn
            ) x ON x.msn = e.msn AND x.first_date = e.stat_date
            WHERE e.msn IS NOT NULL AND e.msn != ''
              AND NOT EXISTS (SELECT 1 FROM compass_sku_sales s2 WHERE s2.msn = e.msn)
        ) t
        WHERE t.rn = 1
    """.trimIndent()

    /**
     * 货号级日汇总：供应商分析按「日 × 仓 × 货号」预聚合，
     * 页面查询再关联货号供应商映射，避免对百万级明细做区间 GROUP BY。
     */
    private fun buildMsnDailySql(rules: List<WarehousePrefixRule>): String = """
        INSERT INTO compass_msn_sales_daily_build
        SELECT stat_date, warehouse, msn, osn,
               SUM(sales_qty), SUM(sales_amount), SUM(exposure_uv), SUM(detail_uv),
               SUM(favorite_count), SUM(cart_uv), SUM(customer_count)
        FROM (
            SELECT s.stat_date,
                   ${warehouseCase("s.msn", rules)} AS warehouse,
                   s.msn, COALESCE(s.osn, '') AS osn,
                   s.sales_qty, s.sales_amount, s.exposure_uv, s.detail_uv,
                   s.favorite_count, s.cart_uv, s.customer_count
            FROM compass_sku_sales s
            WHERE s.msn IS NOT NULL AND s.msn != ''
            UNION ALL
            SELECT e.stat_date,
                   '$VIP_EXTERNAL_WAREHOUSE' AS warehouse,
                   e.msn, '' AS osn,
                   e.sales_qty, e.sales_amount, 0, 0, 0, 0, e.customer_count
            FROM vip_external_sales_detail e
            WHERE e.msn IS NOT NULL AND e.msn != ''
        ) t
        GROUP BY stat_date, warehouse, msn, osn
    """.trimIndent()
}
