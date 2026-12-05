package com.soofashion.mpts.module.ses.provider

import com.soofashion.mpts.common.config.SesConfig
import jakarta.mail.Authenticator
import jakarta.mail.Message
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.springframework.stereotype.Component
import java.util.Properties

/**
 * 基于 JavaMail 的通用 SMTP 邮件发送实现（默认邮件渠道）。
 *
 * 所有连接参数（host/port/SSL/账号/授权码/发件人）每次发送时从 sys_config 动态读取，
 * 不在构造期创建客户端，凭证为空时不会导致启动失败，仅在真正发送时给出明确报错。
 */
@Component
class SmtpSesProvider(
    private val sesConfig: SesConfig
) : SesProvider {

    override fun getType() = "smtp"

    override fun sendCode(mail: String, fromEmailAddress: String, templateId: String, code: String?): String {
        val host = sesConfig.smtpHost
        if (host.isBlank()) {
            throw RuntimeException("SMTP 服务器地址未配置")
        }
        val port = sesConfig.smtpPort
        val username = sesConfig.smtpUsername
        val password = sesConfig.smtpPassword
        val from = sesConfig.smtpFrom.ifBlank { fromEmailAddress }
        if (from.isBlank()) {
            throw RuntimeException("发件人邮箱未配置")
        }

        val props = Properties()
        props["mail.smtp.host"] = host
        props["mail.smtp.port"] = port
        props["mail.smtp.auth"] = sesConfig.smtpAuth.toString()
        if (sesConfig.smtpSsl) {
            // SSL 直连（465）
            props["mail.smtp.ssl.enable"] = "true"
            props["mail.smtp.socketFactory.port"] = port
            props["mail.smtp.socketFactory.class"] = "javax.net.ssl.SSLSocketFactory"
        } else {
            // STARTTLS（587）
            props["mail.smtp.starttls.enable"] = "true"
        }

        val session = if (sesConfig.smtpAuth) {
            Session.getInstance(props, object : Authenticator() {
                override fun getPasswordAuthentication() = PasswordAuthentication(username, password)
            })
        } else {
            Session.getInstance(props)
        }

        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(from))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(mail))
            subject = "登录验证码"
            setContent(
                "<html><body>" +
                    "<p>您正在登录，验证码为：<b style='font-size:18px;letter-spacing:2px;'>$code</b></p>" +
                    "<p>该验证码 5 分钟内有效，请勿泄露给他人。</p>" +
                    "</body></html>",
                "text/html; charset=UTF-8"
            )
        }

        Transport.send(message)
        return "smtp:$from"
    }
}
