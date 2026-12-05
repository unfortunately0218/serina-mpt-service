package com.soofashion.mpts.module.system.controller

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.storage.service.FileStorageService
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.beans.factory.annotation.Value
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 站点公开信息（无需登录），供登录页、侧边栏与页面底部展示。
 */
@RestController
@RequestMapping("/api/site")
class SiteInfoController(
    private val sysConfigService: SysConfigService,
    private val fileStorageService: FileStorageService,
    private val objectMapper: ObjectMapper,
    @Value($$"${app.version:}") private val appVersion: String
) {
    @GetMapping("/info")
    fun info(): ResponseResult<SiteInfo> {
        val logoKey = sysConfigService.getValue("site.logo").trim()
        val fastEnterRaw = sysConfigService.getValue("site.fastEnter").trim()
        val fastEnter: Map<String, Any?>? = if (fastEnterRaw.isEmpty()) {
            null
        } else {
            // 配置损坏时回退到前端内置默认值，避免登录页/顶栏整体报错
            runCatching {
                objectMapper.readValue(fastEnterRaw, object : TypeReference<Map<String, Any?>>() {})
            }.getOrNull()
        }
        return ResponseResult.success(
            SiteInfo(
                title = sysConfigService.getValue("site.title", DEFAULT_TITLE).trim()
                    .ifEmpty { DEFAULT_TITLE },
                logoUrl = if (logoKey.isEmpty()) null else fileStorageService.resolveUrl(logoKey),
                icp = sysConfigService.getValue("site.icp"),
                author = sysConfigService.getValue("site.author").trim(),
                backendVersion = appVersion.trim(),
                copyrightZh = sysConfigService.getValue("site.copyrightZh").trim(),
                copyrightEn = sysConfigService.getValue("site.copyrightEn").trim(),
                fastEnter = fastEnter
            )
        )
    }

    data class SiteInfo(
        val title: String,
        val logoUrl: String?,
        val icp: String,
        /** 底部展示的作者（site.author 配置），未配置时为空串 */
        val author: String,
        /** 后端构建版本号，取自 Gradle 项目 version */
        val backendVersion: String,
        /** 版权信息（中文），支持 {year} / {title} 占位符，未配置时使用默认版权行 */
        val copyrightZh: String = "",
        /** 版权信息（英文），支持 {year} / {title} 占位符，未配置时使用默认版权行 */
        val copyrightEn: String = "",
        /** 快速入口配置（site.fastEnter JSON），未配置时为 null */
        val fastEnter: Map<String, Any?>? = null
    )

    companion object {
        private const val DEFAULT_TITLE = "MPT"
    }
}
