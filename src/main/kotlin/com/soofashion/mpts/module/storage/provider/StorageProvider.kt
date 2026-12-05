package com.soofashion.mpts.module.storage.provider

import java.io.InputStream

/**
 * 存储提供商类型
 */
enum class StorageType(val code: String, val desc: String) {
    LOCAL("local", "本地存储"),
    ALIYUN("aliyun", "阿里云OSS"),
    TENCENT("tencent", "腾讯云COS");

    companion object {
        fun of(code: String?): StorageType =
            entries.firstOrNull { it.code == code?.lowercase()?.trim() } ?: LOCAL
    }
}

/**
 * 存储结果
 *
 * @param key         存储 key（本地相对路径 / 云对象 key）
 * @param url         可访问 URL
 * @param size        文件大小（字节）
 * @param contentType 内容类型
 */
data class StoredObject(
    val key: String,
    val url: String,
    val size: Long,
    val contentType: String? = null
)

/**
 * 文件存储 Provider 统一抽象
 *
 * 每个 Provider 自己从 sys_config 读取连接配置，云端客户端惰性初始化，
 * 配置变更（sys_config 更新）后通过配置指纹自动重建客户端。
 */
interface StorageProvider {

    /** 提供商类型 */
    fun type(): StorageType

    /**
     * 上传文件（流式）
     *
     * @param key         存储 key
     * @param input       输入流（由调用方负责关闭）
     * @param size        文件大小；未知传 -1
     * @param contentType 内容类型
     */
    fun upload(key: String, input: InputStream, size: Long = -1, contentType: String? = null): StoredObject

    /** 上传文件（字节数组便捷方式） */
    fun upload(key: String, bytes: ByteArray, contentType: String? = null): StoredObject =
        upload(key, bytes.inputStream(), bytes.size.toLong(), contentType)

    /** 删除文件；不存在也返回 true（幂等） */
    fun delete(key: String): Boolean

    /** 文件是否存在 */
    fun exists(key: String): Boolean

    /**
     * 解析为可访问 URL（本地为相对站点路径，云端为域名/CDN 地址）
     */
    fun getUrl(key: String): String

    /**
     * 把"可能是完整 URL、也可能是存储 key"的值归一化为存储 key（写库前调用）。
     * 默认原样返回（云端 provider 的 url 与 key 无法互换推断）。
     */
    fun toKey(raw: String): String = raw

    /**
     * 把"可能是存储 key、也可能是完整 URL"的值解析为可访问 URL（读取时调用）。
     * 绝对 URL 原样返回，其余按 key 走 [getUrl]。
     */
    fun toDisplayUrl(raw: String): String {
        val v = raw.trim()
        if (v.startsWith("http://", true) || v.startsWith("https://", true)) return v
        return getUrl(v)
    }

    /**
     * 按目标显示尺寸生成缩略图 URL（读取时调用）。
     *
     * 云端 Provider 覆写为官方图片处理参数（OSS x-oss-process / COS imageMogr2），
     * 本地存储无图片处理能力，默认回落到原图。
     */
    fun thumbnailUrl(raw: String, width: Int, height: Int): String = toDisplayUrl(raw)

    /** 打开文件输入流（由调用方负责关闭）；不存在抛异常 */
    fun openInputStream(key: String): InputStream
}
