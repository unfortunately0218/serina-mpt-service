package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.EnumValue
import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import com.fasterxml.jackson.annotation.JsonValue
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 数据库实体：product_image 表（商品图片）
 */
@TableName("product_image")
data class ProductImageEntity(

    /** 图片ID */
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 款号 */
    var osn: String = "",

    /** 货号 */
    var msn: String? = null,

    /** 图片类型 */
    var imageType: ImageType = ImageType.MAIN,

    /** 图片链接 */
    var url: String = "",

    /** 排序（同类型内升序） */
    var position: Int = 0,

    /** 创建时间 */
    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    /** 创建人 */
    var creator: String? = null
) : Serializable {

    /**
     * 图片类型
     *
     * @param value 数据库存储值
     * @param desc  业务描述
     */
    enum class ImageType(@EnumValue @get:JsonValue val value: String, val desc: String) {
        /** 列表图（每款每货 1 张） */
        LIST("list", "列表图"),

        /** 透明图（每款每货 1 张） */
        TRANSPARENT("transparent", "透明图"),

        /** 主图（多张） */
        MAIN("main", "主图"),

        /** 详情图（多张） */
        DETAIL("detail", "详情图"),

        /** 吊牌图（多张） */
        HANGTAG("hangtag", "吊牌图");

        /** 该类型每个商品（osn + msn 组合）是否仅允许一张 */
        val single: Boolean
            get() = this == LIST || this == TRANSPARENT

        companion object {
            fun from(value: String?): ImageType? =
                entries.firstOrNull { it.value == value }
        }
    }
}
