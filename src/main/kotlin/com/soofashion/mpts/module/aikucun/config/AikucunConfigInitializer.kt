package com.soofashion.mpts.module.aikucun.config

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
 * 爱库存开放平台自有 sys_config 初始化器：启动时对本模块负责的 key “不存在则插入”，
 * 不修改 system 模块文件、不覆盖已有值（仿 PayConfigInitializer）。
 * 以 ApplicationRunner 在自动建表之后执行，空库启动时 sys_config 尚不存在也不会失败。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
class AikucunConfigInitializer(
    private val sysConfigMapper: SysConfigMapper
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    companion object {
        /** key -> (默认值, 备注) */
        val DEFAULTS: LinkedHashMap<String, Pair<String, String>> = linkedMapOf(
            "aikucun.enabled" to ("false" to "爱库存对接总开关 true/false"),
            "aikucun.env" to ("sandbox" to "环境 prod=生产 / sandbox=沙箱"),
            "aikucun.app_id" to ("" to "爱库存分配的应用 AppID"),
            "aikucun.app_secret" to ("" to "应用 AppSecret（敏感）"),
            "aikucun.app_type" to ("self" to "应用类型 self=自研(默认) / isv=服务商"),
            "aikucun.access_token" to ("" to "ISV 访问令牌（敏感，自动缓存）"),
            "aikucun.refresh_token" to ("" to "ISV 刷新令牌（敏感，自动缓存）"),
            "aikucun.token_expire_time" to ("" to "ISV 令牌过期时间戳（秒）"),
            "aikucun.shop_code" to ("" to "默认店铺编码 shopCode"),
            "aikucun.default_brand_id" to ("" to "发布默认品牌 brandId"),
            "aikucun.default_category_code" to ("" to "发布默认三级类目 categoryCode"),
            "aikucun.default_product_type_code" to ("" to "发布默认商品类型 productTypeCode"),
            "aikucun.seven_day_return" to ("1" to "7天无理由 0不支持/1支持/2拆封后不支持/3激活后不支持"),
            "aikucun.exchange_goods" to ("true" to "是否支持换货 true/false"),
            "aikucun.default_gender" to ("女" to "基本属性-性别默认值"),
            "aikucun.default_unit" to ("件" to "基本属性-单位默认值"),
            "aikucun.default_origin_country" to ("中国" to "基本属性-原产国默认值"),
            "aikucun.price.supply_ratio" to ("0.4" to "供货价=销售价×比例"),
            "aikucun.price.crossed_use_market" to ("true" to "划线价优先取市场价 true/false"),
            "aikucun.price.crossed_ratio" to ("1.2" to "划线价=销售价×比例（无市场价时）"),
            "aikucun.price.low_ratio" to ("1.0" to "全网最低价=销售价×比例")
        )

        /** 敏感 key（管理端 GET 时脱敏，PUT 时拒绝 **** 掩码） */
        val SENSITIVE = setOf(
            "aikucun.app_secret", "aikucun.access_token", "aikucun.refresh_token"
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
                    SysConfigEntity(
                        configKey = key,
                        configValue = pair.first,
                        remark = pair.second
                    )
                )
                inserted++
            }
        }
        log.info("aikucun 配置初始化完成，新增缺失 key {} 个（共 {} 个）", inserted, DEFAULTS.size)
    }
}
