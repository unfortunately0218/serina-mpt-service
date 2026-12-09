package com.soofashion.mpts.module.wps.config

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.system.dao.SysConfigMapper
import com.soofashion.mpts.module.system.entity.SysConfigEntity
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * WPS 开放平台（金山文档）配置初始化：不存在则插入，不覆盖已有值。
 * AppID / AppSecret 不预置默认值，未配置时前端不展示补货在途相关功能。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
class WpsConfigInitializer(
    private val sysConfigMapper: SysConfigMapper
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    companion object {
        val DEFAULTS: LinkedHashMap<String, Pair<String, String>> = linkedMapOf(
            "wps.app_id" to ("" to "金山文档开放平台 AppID"),
            "wps.app_secret" to ("" to "金山文档开放平台 AppSecret（敏感）"),
            "wps.doc_link" to ("" to "补货在途表格文档链接（可配置）"),
            "wps.doc_token" to ("" to "已解析的金山文档 ID（file_token）"),
            "wps.access_token" to ("" to "OAuth2 access_token（敏感，自动维护）"),
            "wps.refresh_token" to ("" to "OAuth2 refresh_token（敏感，自动维护）"),
            "wps.token_expire_at" to ("" to "access_token 过期时间戳（秒）"),
            "wps.authorized_at" to ("" to "最近一次授权成功时间"),
            "wps.callback_base" to ("" to "OAuth2 回调网关前缀，如 https://serinaserver.soofashion.cn；空则按当前请求域名生成"),
            "wps.last_import_at" to ("" to "最近一次导入补货在途时间"),
            "wps.last_import_count" to ("0" to "最近一次导入补货在途条码数")
        )
    }

    override fun run(args: ApplicationArguments) {
        var inserted = 0
        DEFAULTS.forEach { (key, pair) ->
            val exists = sysConfigMapper.selectCount(
                QueryWrapper<SysConfigEntity>().eq("config_key", key)
            ) ?: 0L
            if (exists == 0L) {
                sysConfigMapper.insert(
                    SysConfigEntity(configKey = key, configValue = pair.first, remark = pair.second)
                )
                inserted++
            }
        }
        log.info("WPS 配置初始化完成，新增缺失 key {} 个（共 {} 个）", inserted, DEFAULTS.size)
    }
}
