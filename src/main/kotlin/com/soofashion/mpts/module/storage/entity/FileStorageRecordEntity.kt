package com.soofashion.mpts.module.storage.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.time.LocalDateTime

/**
 * 文件存储记录（用于秒传/内容去重）
 *
 * 同一文件内容 hash 只存储一份；切换 Provider 后会按新 Provider 重新落地，
 * 但 hash 记录仍可用于判断"该内容是否已在当前存储中存在"。
 */
@TableName("file_storage_record")
data class FileStorageRecordEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 整文件内容 hash */
    @TableField("file_hash")
    var fileHash: String = "",

    /** 原始文件名 */
    @TableField("file_name")
    var fileName: String? = null,

    /** 存储 key（本地相对路径 / 云对象 key） */
    @TableField("storage_key")
    var storageKey: String = "",

    /** 可访问 URL */
    var url: String = "",

    /** 文件大小（字节） */
    @TableField("file_size")
    var fileSize: Long = 0,

    /** 存储提供商（local/aliyun/tencent） */
    var provider: String = "local",

    /** 内容类型 */
    @TableField("content_type")
    var contentType: String? = null,

    /** 业务类型（product-image/archive 等） */
    @TableField("biz_type")
    var bizType: String? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    var creator: String? = null
)
