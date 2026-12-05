package com.soofashion.mpts.module.aikucun.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 爱库存发布记录 aikucun_publish_record
 */
@TableName("aikucun_publish_record")
data class AikucunPublishRecordEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 本地商品ID */
    var productId: Long? = null,

    /** 款号 */
    var osn: String = "",

    /** 商品名 */
    var productName: String = "",

    /** 品牌 */
    var brandId: String = "",

    /** 类目 */
    var categoryCode: String = "",

    /** 商品类型 */
    var productTypeCode: String = "",

    /** 平台回写 SPU 编码 */
    var itemCode: String? = null,

    /** PENDING / SUCCESS / FAILED */
    var status: String = "PENDING",

    /** 渠道环境 prod/sandbox */
    var channelEnv: String = "",

    var imageCount: Int = 0,

    var skuCount: Int = 0,

    var requestJson: String? = null,

    var responseJson: String? = null,

    var errorMessage: String? = null,

    var createdBy: String? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_SUCCESS = "SUCCESS"
        const val STATUS_FAILED = "FAILED"
    }
}
