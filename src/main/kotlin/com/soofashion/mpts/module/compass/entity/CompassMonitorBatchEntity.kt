package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 罗盘款式监控批次：起始日期 + 选款 + 阈值配置 + 监控状态。
 * 监控中的批次持续按「起始日期 ~ 最新数据日期」聚合，停止后冻结快照。
 */
@TableName("compass_monitor_batch")
data class CompassMonitorBatchEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var name: String = "",

    /** 监控起始日期（用户配置） */
    var startDate: LocalDate = LocalDate.now(),

    /** 最近一次计算的数据截止日期（系统写入，可能为空表示暂无数据） */
    var endDate: LocalDate? = null,

    /** 监控状态：ACTIVE 监控中 / STOPPED 已停止 */
    var status: String = "ACTIVE",

    var stoppedAt: LocalDateTime? = null,

    /** 高曝光标准：品类平均曝光倍率 */
    var highExposureRatio: BigDecimal = BigDecimal("2"),

    /** 低曝光标准：品类平均曝光倍率 */
    var lowExposureRatio: BigDecimal = BigDecimal("0.5"),

    /** 低曝光标准：实际值 */
    var lowExposureActual: Int = 100,

    /** 高曝光标准：实际值 */
    var highExposureActual: Int = 1000,

    /** 高点击标准（百分比，如 7 表示 7%） */
    var highClickRate: BigDecimal = BigDecimal("7"),

    /** 低点击标准（百分比，如 3.5 表示 3.5%） */
    var lowClickRate: BigDecimal = BigDecimal("3.5"),

    /** 高收藏加购标准：品类平均收藏加购倍率 */
    var highFavCartRatio: BigDecimal = BigDecimal("2.5"),

    /** 低收藏加购标准：品类平均收藏加购倍率 */
    var lowFavCartRatio: BigDecimal = BigDecimal("0.5"),

    /** 低收藏加购标准：实际值 */
    var lowFavCartActual: Int = 2,

    /** 高收藏加购标准：实际值 */
    var highFavCartActual: Int = 10,

    /** 爆款日均销售标准 */
    var hotDailySales: BigDecimal = BigDecimal("10"),

    /** 热销款日均销售标准 */
    var warmDailySales: BigDecimal = BigDecimal("3"),

    /** 滞销款日均销售标准 */
    var slowDailySales: BigDecimal = BigDecimal("0.1"),

    /** 快照款式数 */
    var styleCount: Int = 0,

    /** 区间内实际有数据的天数 */
    var dataDays: Int = 0,

    var computedAt: LocalDateTime? = null,

    var createdBy: String = "",

    var createTime: LocalDateTime? = null,

    var updateTime: LocalDateTime? = null,

    /** 已选款式数（非表字段，列表查询时填充） */
    @TableField(exist = false)
    var selectedCount: Int = 0,

    /** 已选款式包含的货号数（非表字段，列表查询时填充） */
    @TableField(exist = false)
    var selectedMsnCount: Int = 0,

    /** 快照有效货号数（非表字段，列表查询时填充） */
    @TableField(exist = false)
    var msnCount: Int = 0,

    /** 有可执行优化建议的款数（不含补货类与“表现良好”兜底建议） */
    @TableField(exist = false)
    var suggestionCount: Int = 0,

    /** 即将缺货款数（可售天数 ≤ 14 天） */
    @TableField(exist = false)
    var lowStockCount: Int = 0,

    /** 已断货款数（有动销但总库存为 0） */
    @TableField(exist = false)
    var outOfStockCount: Int = 0,

    /** 需要重点关注的款数（长期滞销 / 新品启动快） */
    @TableField(exist = false)
    var focusCount: Int = 0
) : Serializable
