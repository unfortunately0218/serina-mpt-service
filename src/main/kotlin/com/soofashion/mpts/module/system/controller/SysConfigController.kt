package com.soofashion.mpts.module.system.controller

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.storage.service.ContentHash
import com.soofashion.mpts.module.storage.service.FileStorageService
import com.soofashion.mpts.module.system.dao.SysConfigMapper
import com.soofashion.mpts.module.system.entity.SysConfigEntity
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.time.LocalDateTime

/**
 * 系统配置管理（sys_config 全量 key）。读取需要 system:config:view，写入需要 system:config:write。
 */
@RestController
@RequestMapping("/api/admin/config")
class SysConfigController(
    private val sysConfigMapper: SysConfigMapper,
    private val sysConfigService: SysConfigService,
    private val fileStorageService: FileStorageService
) {

    companion object {
        /** 与 AdminPayController 保持一致的脱敏 key */
        private val SENSITIVE = setOf(
            "pay.alipay.private_key", "pay.alipay.public_key",
            "pay.wechat.api_v3_key", "pay.wechat.private_key", "pay.wechat.cert_serial_no",
            "weather.uapi.key"
        )

        /** 兜底：key 本身暗示凭证的也脱敏（非 pay 前缀的自定义密钥类配置） */
        private val SENSITIVE_HINTS = listOf("private", "secret", "password", "api_v3")

        /** key 含敏感词但实际是普通数值配置，不参与脱敏 */
        private val NON_SENSITIVE = setOf("sign.secret.expire.hours")

        /** 发信模板（短信/邮件）类配置一律不脱敏：模板 ID/CODE 不是凭证，需明文回显便于核对 */
        private val NON_SENSITIVE_HINTS = listOf(".template.")

        /** 运行时状态键（非人工配置），不出现在配置列表中 */
        private const val HIDDEN_PREFIX = "ai.agent.session."

        fun isSensitive(key: String): Boolean {
            val lower = key.lowercase()
            if (lower in NON_SENSITIVE) return false
            if (NON_SENSITIVE_HINTS.any { lower.contains(it) }) return false
            return lower in SENSITIVE || SENSITIVE_HINTS.any { lower.contains(it) }
        }

        fun mask(v: String): String {
            if (v.isBlank()) return ""
            if (v.length <= 8) return "****"
            return v.take(6) + "****" + v.takeLast(4)
        }

        private const val LOGO_MAX_BYTES = 2L * 1024 * 1024
        private val LOGO_EXT_TO_CONTENT_TYPE = mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "webp" to "image/webp"
        )
    }

    /** 配置项行（value 已按敏感度脱敏） */
    data class ConfigItem(
        val id: Long?,
        val configKey: String?,
        val configValue: String?,
        val remark: String?,
        val updateTime: LocalDateTime?
    )

    /**
     * 全部配置项（可按 config_key / remark 关键字过滤）
     */
    @RequiresPermission("system:config:view")
    @GetMapping("/list")
    fun list(@RequestParam(required = false) keyword: String?): ResponseResult<List<ConfigItem>> {
        val wrapper = QueryWrapper<SysConfigEntity>()
            .notLikeRight("config_key", HIDDEN_PREFIX)
            .orderByAsc("config_key")
        if (!keyword.isNullOrBlank()) {
            wrapper.and {
                it.like("config_key", keyword).or().like("remark", keyword)
            }
        }
        val rows = sysConfigMapper.selectList(wrapper).map {
            ConfigItem(
                id = it.id,
                configKey = it.configKey,
                configValue = if (isSensitive(it.configKey ?: "")) mask(it.configValue ?: "") else it.configValue,
                remark = it.remark,
                updateTime = it.updateTime
            )
        }
        return ResponseResult.success(rows)
    }

    /**
     * 更新单个配置项（key 不存在则自动新增；脱敏占位不允许回传，避免覆盖真实凭证）
     */
    @OperationLog(module = "系统配置", action = "更新系统配置")
    @RequiresPermission("system:config:write")
    @PutMapping
    fun update(@RequestBody body: ConfigUpdateDTO): ResponseResult<Boolean> {
        val key = body.configKey?.trim().orEmpty()
        if (key.isEmpty()) return ResponseResult.error("configKey 不能为空")
        val value = body.configValue?.trim().orEmpty()
        if (value.contains("****")) return ResponseResult.error("该字段为脱敏展示值，请输入真实值或不修改")
        val previousLogo = sysConfigService.getValue("site.logo")
        sysConfigService.upsertValues(listOf(key to value))
        cleanupReplacedLogo(previousLogo, listOf(key to value))
        return ResponseResult.success(true)
    }

    /**
     * 批量更新配置项（key 不存在则自动新增；任意一项为脱敏占位则整批拒绝）
     */
    @OperationLog(module = "系统配置", action = "批量更新系统配置")
    @RequiresPermission("system:config:write")
    @PutMapping("/batch")
    fun batchUpdate(@RequestBody body: ConfigBatchUpdateDTO): ResponseResult<Boolean> {
        val items = body.items.orEmpty()
        if (items.isEmpty()) return ResponseResult.error("配置项不能为空")
        val values = items.map { item ->
            val key = item.configKey?.trim().orEmpty()
            if (key.isEmpty()) return ResponseResult.error("configKey 不能为空")
            val value = item.configValue?.trim().orEmpty()
            if (value.contains("****")) {
                return ResponseResult.error("配置项 $key 为脱敏展示值，请输入真实值或不修改")
            }
            key to value
        }
        val previousLogo = sysConfigService.getValue("site.logo")
        sysConfigService.upsertValues(values)
        cleanupReplacedLogo(previousLogo, values)
        return ResponseResult.success(true)
    }

    /**
     * 上传网站 Logo（png/jpg/jpeg/webp，≤2MB），按内容 MD5 寻址并同步写入 site.logo
     */
    @OperationLog(module = "系统配置", action = "上传网站Logo")
    @RequiresPermission("system:config:write")
    @PostMapping("/site-logo")
    fun uploadSiteLogo(@RequestParam("file") file: MultipartFile): ResponseResult<Map<String, Any?>> {
        if (file.isEmpty) return ResponseResult.error("请选择 Logo 文件")
        if (file.size > LOGO_MAX_BYTES) return ResponseResult.error("Logo 大小不能超过 2MB")

        val ext = file.originalFilename.orEmpty().substringAfterLast('.', "").lowercase()
        val expectedContentType = LOGO_EXT_TO_CONTENT_TYPE[ext]
            ?: return ResponseResult.error("仅支持 png/jpg/jpeg/webp 格式")
        val actualType = file.contentType?.lowercase().orEmpty()
        val typeOk = when (expectedContentType) {
            "image/jpeg" -> actualType == "image/jpeg" || actualType == "image/pjpeg"
            "image/png" -> actualType == "image/png"
            "image/webp" -> actualType == "image/webp"
            else -> false
        }
        if (!typeOk) return ResponseResult.error("文件内容与扩展名不匹配，仅支持 png/jpg/jpeg/webp")

        val previousLogo = sysConfigService.getValue("site.logo")
        val bytes = file.bytes
        val key = fileStorageService.contentKeyOf(bytes, "site-logo.$ext")
        val stored = fileStorageService.store(key, bytes, expectedContentType)
        // 站点 Logo 是单值配置，补一条去重记录供迁移/秒传判断所属存储
        fileStorageService.upsertRecord(
            hash = ContentHash.md5(bytes),
            fileName = "site-logo.$ext",
            stored = stored,
            bizType = "site-logo",
            creator = "config"
        )
        sysConfigService.upsertValues(listOf("site.logo" to key))
        cleanupReplacedLogo(previousLogo, listOf("site.logo" to key))

        return ResponseResult.success(
            mapOf("key" to key, "url" to fileStorageService.resolveUrl(key))
        )
    }

    /** 站点 Logo 被替换或清空后，清理不再被引用的旧文件 */
    private fun cleanupReplacedLogo(previousLogo: String, updates: List<Pair<String, String>>) {
        val newLogo = updates.firstOrNull { it.first == "site.logo" }?.second ?: return
        if (previousLogo.isNotBlank() && previousLogo.trim() != newLogo) {
            runCatching { fileStorageService.deleteIfUnused(previousLogo) }
        }
    }

    data class ConfigUpdateDTO(
        val configKey: String? = null,
        val configValue: String? = null
    )

    data class ConfigBatchUpdateDTO(
        val items: List<ConfigUpdateDTO>? = null
    )

}
