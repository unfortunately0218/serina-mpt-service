package com.soofashion.mpts.module.inventory.service

import org.springframework.stereotype.Component

/**
 * 断货预估缓存版本号。
 *
 * 聚水潭订单 / 箱库存 / 云仓库存导入完成后调用 [invalidate]，
 * 断货预估的目录缓存、主数据缓存与预估结果随即全部作废，下一次请求重算，
 * 避免「刚导入完还看到旧数字」。
 */
@Component
class StockoutForecastCache {

    @Volatile
    private var version: Long = 0L

    fun version(): Long = version

    fun invalidate() {
        version++
    }
}
