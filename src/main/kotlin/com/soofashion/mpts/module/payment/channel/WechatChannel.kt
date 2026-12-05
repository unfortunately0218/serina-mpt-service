package com.soofashion.mpts.module.payment.channel

import com.soofashion.mpts.module.order.service.PayableOrderInfo
import com.soofashion.mpts.module.payment.config.PayConfigStore
import com.wechat.pay.java.core.RSAAutoCertificateConfig
import com.wechat.pay.java.core.notification.NotificationParser
import com.wechat.pay.java.core.notification.RequestParam
import com.wechat.pay.java.service.payments.nativepay.NativePayService
import com.wechat.pay.java.service.payments.nativepay.model.Amount
import com.wechat.pay.java.service.payments.nativepay.model.PrepayRequest
import com.wechat.pay.java.service.payments.nativepay.model.QueryOrderByOutTradeNoRequest
import com.wechat.pay.java.service.payments.model.Transaction
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference

/**
 * 微信支付 APIv3 Native（扫码）。
 * 平台证书由 RSAAutoCertificateConfig 自动下载并验签；回调由 NotificationParser 用
 * apiV3Key 做 AES-GCM 解密。
 */
@Component
class WechatChannel(
    private val cfg: PayConfigStore
) : PayChannel {

    private val log = LoggerFactory.getLogger(javaClass)

    private data class WxHolder(
        val key: String,
        val config: RSAAutoCertificateConfig,
        val service: NativePayService,
        val parser: NotificationParser
    )

    private val holder = AtomicReference<WxHolder?>()

    override fun code(): String = "wechat"

    override fun available(): Boolean = cfg.wechatEnabled() &&
        cfg.wechatAppId().isNotBlank() &&
        cfg.wechatMchId().isNotBlank() &&
        cfg.wechatApiV3Key().isNotBlank() &&
        cfg.wechatCertSerialNo().isNotBlank() &&
        cfg.wechatPrivateKey().isNotBlank()

    private fun buildHolder(): WxHolder {
        if (!available()) throw PayConfigException("微信支付未开启或凭证不完整")
        val key = "${cfg.wechatMchId()}|${cfg.wechatCertSerialNo()}|${cfg.wechatApiV3Key().hashCode()}"
        holder.get()?.let { if (it.key == key) return it }

        val pem = normalizePem(cfg.wechatPrivateKey())
        val keyFile: Path = Files.createTempFile("wx_merchant_", ".pem").apply {
            Files.writeString(this, pem)
            this.toFile().deleteOnExit()
        }
        val config = RSAAutoCertificateConfig.Builder()
            .merchantId(cfg.wechatMchId())
            .privateKeyFromPath(keyFile.toAbsolutePath().toString())
            .merchantSerialNumber(cfg.wechatCertSerialNo())
            .apiV3Key(cfg.wechatApiV3Key())
            .build()
        val service = NativePayService.Builder().config(config).build()
        val parser = NotificationParser(config)
        val h = WxHolder(key, config, service, parser)
        holder.set(h)
        return h
    }

    /** 私钥统一为带 BEGIN/END 的 PEM 正文 */
    private fun normalizePem(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("-----BEGIN")) return trimmed
        return "-----BEGIN PRIVATE KEY-----\n$trimmed\n-----END PRIVATE KEY-----\n"
    }

    override fun createPayment(order: PayableOrderInfo): PrepayResult {
        val h = buildHolder()
        val amt = Amount().apply {
            total = order.payAmount.multiply(BigDecimal(100))
                .setScale(0, RoundingMode.HALF_UP).intValueExact()
        }
        val req = PrepayRequest().apply {
            appid = cfg.wechatAppId()
            mchid = cfg.wechatMchId()
            description = order.subject
            outTradeNo = order.orderNo
            notifyUrl = cfg.wechatNotifyUrl()
            amount = amt
        }
        val resp = h.service.prepay(req)
        return PrepayResult(
            channel = code(),
            payType = "QR",
            codeUrl = resp.codeUrl,
            orderNo = order.orderNo,
            amount = order.payAmount
        )
    }

    override fun parseNotify(req: NotifyRequest): VerifiedNotify {
        return try {
            val h = buildHolder()
            val serial = req.headers["wechatpay-serial"] ?: ""
            val nonce = req.headers["wechatpay-nonce"] ?: ""
            val signature = req.headers["wechatpay-signature"] ?: ""
            val timestamp = req.headers["wechatpay-timestamp"] ?: ""
            val signType = req.headers["wechatpay-signature-type"]?.takeIf { it.isNotBlank() }
                ?: "WECHATPAY2-SHA256-RSA2048"
            val requestParam = RequestParam.Builder()
                .serialNumber(serial)
                .nonce(nonce)
                .signature(signature)
                .timestamp(timestamp)
                .signType(signType)
                .body(req.body)
                .build()
            val t: Transaction = h.parser.parse(requestParam, Transaction::class.java)
            val paid = t.tradeState == Transaction.TradeStateEnum.SUCCESS
            VerifiedNotify(
                success = paid,
                orderNo = t.outTradeNo,
                transactionNo = t.transactionId,
                amount = t.amount?.total?.toBigDecimal()?.divide(BigDecimal(100), 2, RoundingMode.HALF_UP),
                paidAt = toLocal(t.successTime),
                raw = req.body
            )
        } catch (e: Exception) {
            log.error("微信回调验签/解密失败", e)
            VerifiedNotify(false, raw = req.body)
        }
    }

    override fun queryOrder(orderNo: String): ChannelQueryResult? {
        return try {
            val h = buildHolder()
            val q = QueryOrderByOutTradeNoRequest().apply { outTradeNo = orderNo }
            val t = h.service.queryOrderByOutTradeNo(q)
            val paid = t.tradeState == Transaction.TradeStateEnum.SUCCESS
            ChannelQueryResult(
                paid = paid,
                orderNo = t.outTradeNo ?: orderNo,
                transactionNo = t.transactionId,
                amount = t.amount?.total?.toBigDecimal()?.divide(BigDecimal(100), 2, RoundingMode.HALF_UP),
                paidAt = toLocal(t.successTime)
            )
        } catch (e: Exception) {
            log.error("微信查单失败 orderNo={}", orderNo, e)
            null
        }
    }

    /** successTime 在不同版本可能是 OffsetDateTime / String，统一转 LocalDateTime */
    private fun toLocal(v: Any?): LocalDateTime? = when (v) {
        is LocalDateTime -> v
        is java.time.OffsetDateTime -> v.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
        is java.util.Date -> v.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime()
        is String -> runCatching {
            java.time.OffsetDateTime.parse(v).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()
        }.getOrNull()
        else -> null
    }
}
