package com.soofashion.mpts.module.ecommerce.mq

import com.soofashion.mpts.common.mq.AsyncImportRunner
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopDailyImportService
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopTargetService
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopYearTargetService
import com.soofashion.mpts.module.ecommerce.service.PddDailyImportService
import com.soofashion.mpts.module.ecommerce.service.TmallDailyImportService
import com.soofashion.mpts.module.ecommerce.service.VipExternalSalesService
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile

/** 天猫日销导入执行器 */
@Component
class TmallDailyImportRunner(
    private val service: TmallDailyImportService
) : AsyncImportRunner {
    override fun taskType(): String = AsyncImportTypes.TMALL_DAILY

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any =
        service.importExcel(single(files))
}

/** 拼多多日销导入执行器 */
@Component
class PddDailyImportRunner(
    private val service: PddDailyImportService
) : AsyncImportRunner {
    override fun taskType(): String = AsyncImportTypes.PDD_DAILY

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any =
        service.importExcel(single(files))
}

/** 店铺日销导入执行器 */
@Component
class ShopDailyImportRunner(
    private val service: EcommerceShopDailyImportService
) : AsyncImportRunner {
    override fun taskType(): String = AsyncImportTypes.SHOP_DAILY

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any =
        service.importExcel(single(files))
}

/** 店铺月度目标导入执行器 */
@Component
class ShopTargetImportRunner(
    private val service: EcommerceShopTargetService
) : AsyncImportRunner {
    override fun taskType(): String = AsyncImportTypes.SHOP_TARGET

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any =
        service.importExcel(single(files))
}

/** 店铺年度目标导入执行器 */
@Component
class ShopYearTargetImportRunner(
    private val service: EcommerceShopYearTargetService
) : AsyncImportRunner {
    override fun taskType(): String = AsyncImportTypes.SHOP_YEAR_TARGET

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any =
        service.importExcel(single(files))
}

/** 唯品会站外销售明细导入执行器 */
@Component
class VipExternalSalesImportRunner(
    private val service: VipExternalSalesService
) : AsyncImportRunner {
    override fun taskType(): String = AsyncImportTypes.VIP_EXTERNAL_SALES

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any {
        val importedBy = (extra["userId"] as? Number)?.toLong()
        return service.importExcel(single(files), importedBy)
    }
}

/** 单文件导入取 form 字段 file */
private fun single(files: Map<String, MultipartFile>): MultipartFile =
    files["file"] ?: files.values.firstOrNull() ?: error("缺少导入文件")
