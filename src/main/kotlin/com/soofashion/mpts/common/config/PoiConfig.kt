package com.soofashion.mpts.common.config

import org.apache.poi.util.IOUtils
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Configuration

/**
 * POI 全局配置。
 *
 * 大号 xlsx 的 sharedStrings 等 zip 记录可能超过 POI 默认 100MB 上限，触发：
 * "Tried to read data but the maximum length for this record type is 100,000,000"。
 * 提高上限后，罗盘销售 / 商品资料 / 箱及仓位库存等所有 Excel 导入共用该配置。
 */
@Configuration
class PoiConfig {

    init {
        IOUtils.setByteArrayMaxOverride(MAX_RECORD_LENGTH)
        LoggerFactory.getLogger(PoiConfig::class.java)
            .info("POI max byte array override set to {}", MAX_RECORD_LENGTH)
    }

    companion object {
        /** 512MB，足以覆盖常规大导出，同时避免异常文件无限申请内存 */
        private const val MAX_RECORD_LENGTH = 512_000_000
    }
}
