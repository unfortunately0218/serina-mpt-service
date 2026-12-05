package com.soofashion.mpts.module.payment.channel

import com.alipay.api.AlipayClient
import com.alipay.api.DefaultAlipayClient
import com.alipay.api.internal.util.AlipaySignature
import com.alipay.api.request.AlipayTradePagePayRequest
import com.alipay.api.request.AlipayTradeQueryRequest
import com.alipay.api.response.AlipayTradeQueryResponse
import com.soofashion.mpts.module.order.service.PayableOrderInfo
import com.soofashion.mpts.module.payment.config.PayConfigStore
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 支付宝电脑网站支付（可跳转支付页；如需二维码可改 precreate）。
 * 异步回调以支付宝公钥做 RSA2 验签。
 */
@Component
class AlipayChannel(
    private val cfg: PayConfigStore
) : PayChannel {

    private val log = LoggerFactory.getLogger(javaClass)
    private val charset = "UTF-8"
    private val sigType = "RSA2"
    private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    override fun code(): String = "alipay"

    override fun available(): Boolean = cfg.alipayEnabled() &&
        cfg.alipayAppId().isNotBlank() &&
        cfg.alipayPrivateKey().isNotBlank() &&
        cfg.alipayPublicKey().isNotBlank()

    private fun buildClient(): AlipayClient {
        if (!available()) throw PayConfigException("支付宝未开启或凭证不完整")
        return DefaultAlipayClient(
            cfg.alipayGateway(),
            cfg.alipayAppId(),
            cfg.alipayPrivateKey(),
            "json",
            charset,
            cfg.alipayPublicKey(),
            sigType
        )
    }

    override fun createPayment(order: PayableOrderInfo): PrepayResult {
        val client = buildClient()
        val biz = """{"out_trade_no":"${order.orderNo}","total_amount":"${order.payAmount.setScale(2).toPlainString()}","subject":"${order.subject}","product_code":"FAST_INSTANT_TRADE_PAY"}"""
        val req = AlipayTradePagePayRequest()
        req.notifyUrl = cfg.alipayNotifyUrl()
        req.returnUrl = cfg.alipayReturnUrl()
        req.bizContent = biz
        // GET 方式返回可直接跳转的支付 URL
        val resp = client.pageExecute(req, "GET")
        return PrepayResult(
            channel = code(),
            payType = "URL",
            payUrl = resp.body,
            orderNo = order.orderNo,
            amount = order.payAmount
        )
    }

    override fun parseNotify(req: NotifyRequest): VerifiedNotify {
        val raw = req.params.entries.joinToString("&") { "${it.key}=${it.value}" }
        return try {
            // 支付宝公钥验签
            val ok = AlipaySignature.rsaCheckV1(req.params, cfg.alipayPublicKey(), charset, sigType)
            if (!ok) {
                log.warn("支付宝回调验签失败 orderNo={}", req.params["out_trade_no"])
                return VerifiedNotify(false, raw = raw)
            }
            val tradeStatus = req.params["trade_status"]
            val success = tradeStatus == "TRADE_SUCCESS" || tradeStatus == "TRADE_FINISHED"
            VerifiedNotify(
                success = success,
                orderNo = req.params["out_trade_no"],
                transactionNo = req.params["trade_no"],
                amount = req.params["total_amount"]?.let { BigDecimal(it) },
                paidAt = req.params["gmt_payment"]?.let { LocalDateTime.parse(it, timeFmt) },
                raw = raw
            )
        } catch (e: Exception) {
            log.error("支付宝回调解析异常", e)
            VerifiedNotify(false, raw = raw)
        }
    }

    override fun queryOrder(orderNo: String): ChannelQueryResult? {
        return try {
            val client = buildClient()
            val q = AlipayTradeQueryRequest()
            q.bizContent = """{"out_trade_no":"$orderNo"}"""
            val resp: AlipayTradeQueryResponse = client.execute(q)
            if (!resp.isSuccess) return ChannelQueryResult(false)
            val st = resp.tradeStatus
            val paid = st == "TRADE_SUCCESS" || st == "TRADE_FINISHED"
            ChannelQueryResult(
                paid = paid,
                orderNo = resp.outTradeNo ?: orderNo,
                transactionNo = resp.tradeNo,
                amount = resp.totalAmount?.let { BigDecimal(it) },
                paidAt = resp.sendPayDate?.let {
                    it.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime()
                }
            )
        } catch (e: Exception) {
            log.error("支付宝查单失败 orderNo={}", orderNo, e)
            null
        }
    }
}
