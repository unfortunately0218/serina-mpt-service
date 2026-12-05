package com.soofashion.mpts.module.product.vo

import com.soofashion.mpts.module.product.entity.ProductEntity
import java.io.Serializable

/** 质检报告（含可访问 URL） */
data class QualificationReportVO(
    val id: Long? = null,
    val osn: String = "",
    /** 适用颜色，空数组 = 全部颜色 */
    val colors: List<String> = emptyList(),
    /** 适用部位，空数组 = 全部部位 */
    val parts: List<String> = emptyList(),
    /** 颜色展示文本（colors 拼接，兼容旧前端） */
    val color: String = "",
    /** 部位展示文本（parts 拼接，兼容旧前端） */
    val part: String = "",
    /** 部位材质 */
    val material: String = "",
    /** 质检报告编号 */
    val reportNo: String = "",
    val storageKey: String = "",
    val fileName: String = "",
    val fileSize: Long = 0,
    val contentType: String = "",
    val url: String = "",
    /** 列表缩略图（仅图片类型；PDF 由前端按首页渲染） */
    val thumbUrl: String = "",
    val createTime: String? = null,
    val creator: String? = null
) : Serializable

/** 标签图 / 面料证明文件（含可访问 URL） */
data class QualificationFileVO(
    val id: Long? = null,
    val osn: String = "",
    val storageKey: String = "",
    val fileName: String = "",
    val fileSize: Long = 0,
    val contentType: String = "",
    val url: String = "",
    val thumbUrl: String = "",
    val position: Int = 0,
    /** true = 自动取自商品列表吊牌图，非手工资质标签 */
    val auto: Boolean = false,
    val createTime: String? = null,
    val creator: String? = null
) : Serializable

/** 款级资质详情 */
data class QualificationDetailVO(
    val product: ProductEntity? = null,
    val osn: String = "",
    /** 该款 SKU 颜色 */
    val colors: List<String> = emptyList(),
    /** 可选部位（预设 + 已使用） */
    val partOptions: List<String> = emptyList(),
    /** 可选部位材质（预设 + 已使用） */
    val materialOptions: List<String> = emptyList(),
    val fabricProofRequired: Boolean = false,
    val reports: List<QualificationReportVO> = emptyList(),
    val labels: List<QualificationFileVO> = emptyList(),
    val fabricFiles: List<QualificationFileVO> = emptyList()
) : Serializable

/** 质检报告归属：数组为空表示全部 */
data class QualificationScopeVO(
    val colors: List<String> = emptyList(),
    val parts: List<String> = emptyList()
) : Serializable

/** 资质列表项：商品 + 资质汇总 */
data class QualificationListItemVO(
    val product: ProductEntity,
    /** 商品封面缩略图（列表图优先，回退主图） */
    val productThumb: String = "",
    /** 商品封面原图 */
    val productImage: String = "",
    val reportCount: Int = 0,
    val labelCount: Int = 0,
    /** 报告中出现的颜色/部位组合（原值，由前端按语言展示） */
    val reportScopes: List<QualificationScopeVO> = emptyList(),
    /** 质检报告明细，列表按报告拆行展示 */
    val reports: List<QualificationReportVO> = emptyList(),
    /** 标签图；无手工标签时自动回退为商品列表吊牌图 */
    val labels: List<QualificationFileVO> = emptyList(),
    /** 标签是否来自商品吊牌图自动回退 */
    val labelAuto: Boolean = false,
    val fabricProofRequired: Boolean = false,
    val fabricFileCount: Int = 0,
    /** 面料成分证明材料明细（列表展示缩略图） */
    val fabricFiles: List<QualificationFileVO> = emptyList()
) : Serializable

/** 已上传报告库条目（按文件去重，可绑定到多个款） */
data class QualificationReportLibraryVO(
    val storageKey: String = "",
    val fileName: String = "",
    val material: String = "",
    val reportNo: String = "",
    val fileSize: Long = 0,
    val contentType: String = "",
    val url: String = "",
    val usageCount: Int = 0,
    val lastUsedTime: String? = null
) : Serializable
