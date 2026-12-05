package com.soofashion.mpts.module.user.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.common.util.ContactUtil
import com.soofashion.mpts.common.util.StringUtil
import com.soofashion.mpts.module.ses.service.SesSenderService
import com.soofashion.mpts.module.sms.service.SmsSenderService
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.dao.VerifyCodeMapper
import com.soofashion.mpts.module.user.entity.SysUserEntity
import com.soofashion.mpts.module.user.entity.VerifyCodeEntity
import com.soofashion.mpts.module.user.vo.SendCodeVO
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 验证码服务（后台管理端，不自动注册）。
 *
 * - Redis 为权威存储：一次性、带 TTL，校验成功立即删除
 * - 发送前强制【绑定校验】：未在 sys_user 绑定的手机号/邮箱一律拒绝
 * - 全套限流：重发间隔冷却（SET NX）、单联系方式每日上限（INCR）、错误次数上限（INCR）
 * - verify.log-only=true 时不真正调用短信/邮件渠道，只写日志并回传 devCode
 */
@Service
class VerifyCodeService(
    private val sysConfigService: SysConfigService,
    private val passwordEncoder: PasswordEncoder,
    private val verifyCodeMapper: VerifyCodeMapper,
    private val smsSenderService: SmsSenderService,
    private val sesSenderService: SesSenderService,
    private val userMapper: SysUserMapper,
    private val stringRedisTemplate: StringRedisTemplate,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(VerifyCodeService::class.java)

    companion object {
        private const val KEY_CODE = "mp:verify:code:"
        private const val KEY_COOL = "mp:verify:cool:"
        private const val KEY_DAILY = "mp:verify:daily:"
        private const val KEY_ERR = "mp:verify:err:"
        private const val KEY_TICKET = "mp:verify:ticket:"
        /** 绑定联系方式验证通过后的通行票据有效期 */
        private const val TICKET_MINUTES = 10L
    }

    private data class VerifyData(
        val contact: String,
        val type: String,
        val code: String
    )

    /** 校验通过后返回的联系方式 */
    data class VerifiedContact(
        val contactId: String,
        val contactType: VerifyCodeEntity.ContactType
    )

    /** 当前账号已绑定的安全联系方式（手机优先，其次邮箱） */
    data class BoundChannel(
        val channel: String,
        val contact: String,
        val maskedContact: String
    )

    // ---------------- 绑定联系方式安全验证 ----------------

    /**
     * 读取当前账号已绑定的联系方式。手机号优先；都没有则返回 null（此时只能使用旧密码校验）。
     */
    fun boundChannel(userId: Long): BoundChannel? {
        val user = userMapper.selectById(userId) ?: return null
        val phone = user.phone?.trim().orEmpty()
        if (phone.isNotEmpty()) {
            return BoundChannel(
                channel = VerifyCodeEntity.ContactType.PHONE.value,
                contact = phone,
                maskedContact = maskContact(phone, isPhone = true)
            )
        }
        val email = user.email?.trim().orEmpty()
        if (email.isNotEmpty()) {
            return BoundChannel(
                channel = VerifyCodeEntity.ContactType.EMAIL.value,
                contact = email,
                maskedContact = maskContact(email, isPhone = false)
            )
        }
        return null
    }

    private fun maskContact(contact: String, isPhone: Boolean): String {
        return if (isPhone) {
            contact.replaceRange(3, 7, "****")
        } else {
            val at = contact.indexOf('@')
            if (at <= 0) contact else {
                val name = contact.substring(0, at)
                val head = name.take(2)
                "$head***${contact.substring(at)}"
            }
        }
    }

    /**
     * 向当前账号已绑定的手机号/邮箱发送安全验证码。
     * 用于改绑手机/邮箱、修改密码前的身份确认，替代旧密码校验。
     */
    fun sendBoundChannelCode(userId: Long): SendCodeVO {
        val bound = boundChannel(userId)
            ?: throw RuntimeException("当前账号未绑定手机号或邮箱，请使用登录密码验证")
        val contactType = if (bound.channel == VerifyCodeEntity.ContactType.PHONE.value) {
            VerifyCodeEntity.ContactType.PHONE
        } else {
            VerifyCodeEntity.ContactType.EMAIL
        }
        return issueCode(bound.contact, contactType, "ChangePassword")
    }

    /**
     * 校验绑定联系方式验证码，成功后签发一次性安全票据（10 分钟有效）。
     *
     * @param scene 使用场景：change-contact / password，票据与场景绑定
     */
    fun verifyBoundChannelCode(userId: Long, verifyId: String, code: String, scene: String): String {
        val bound = boundChannel(userId)
            ?: throw RuntimeException("当前账号未绑定手机号或邮箱")
        val verified = verifyCode(verifyId, code)
        if (verified.contactId != bound.contact) {
            throw RuntimeException("验证的联系方式与当前绑定账号不一致")
        }
        val ticket = UUID.randomUUID().toString().replace("-", "")
        stringRedisTemplate.opsForValue().set(
            "$KEY_TICKET$ticket",
            "$userId|$scene",
            Duration.ofMinutes(TICKET_MINUTES)
        )
        return ticket
    }

    /** 消费安全票据：票据无效、已过期、已使用或场景不匹配都会失败。 */
    fun consumeBoundTicket(userId: Long, ticket: String?, scene: String) {
        val key = "$KEY_TICKET${ticket?.trim().orEmpty()}"
        if (ticket.isNullOrBlank()) throw RuntimeException("请先验证已绑定的手机号/邮箱")
        val raw = stringRedisTemplate.opsForValue().get(key)
            ?: throw RuntimeException("安全验证已失效，请重新验证")
        stringRedisTemplate.delete(key)
        val parts = raw.split('|')
        if (parts.size != 2 || parts[0] != userId.toString() || parts[1] != scene) {
            throw RuntimeException("安全验证已失效，请重新验证")
        }
    }

    // ---------------- 配置读取 ----------------

    private fun expireMs(): Long = sysConfigService.getValue("verify.expire.ms", "300000").toLongOrNull() ?: 300000L
    private fun codeLength(): Int = sysConfigService.getValue("verify.code.length", "6").toIntOrNull() ?: 6
    private fun resendSeconds(): Long = sysConfigService.getValue("verify.resend.interval.seconds", "60").toLongOrNull() ?: 60L
    private fun dailyLimit(): Long = sysConfigService.getValue("verify.daily.limit", "10").toLongOrNull() ?: 10L
    private fun maxErrorTimes(): Long = sysConfigService.getValue("verify.max.error.times", "5").toLongOrNull() ?: 5L
    private fun logOnly(): Boolean = sysConfigService.getValue("verify.log-only", "true").toBoolean()
    private fun smsEnabled(): Boolean = sysConfigService.getValue("sms.enabled", "true").toBoolean()
    private fun sesEnabled(): Boolean = sysConfigService.getValue("ses.enabled", "false").toBoolean()

    // ---------------- 发送 ----------------

    fun sendVerifyCode(contactIdRaw: String, type: String = "Login"): SendCodeVO {
        val contactId = contactIdRaw.trim()
        val (contactType, column) = detectContact(contactId)

        // 绑定校验：后台不自动注册，未绑定一律拒绝
        val boundUser = userMapper.selectOne(
            QueryWrapper<SysUserEntity>().eq(column, contactId)
        )
        if (boundUser == null) {
            throw RuntimeException("该手机号/邮箱尚未绑定账号，请联系管理员")
        }
        return issueCode(contactId, contactType, type)
    }

    /**
     * 换绑手机号/邮箱发送验证码。与登录发送的区别仅在【占用校验】：
     * 该 contact 已被其他账号占用则拒绝；其余冷却/每日上限/生成/落库/audit 逻辑一致。
     *
     * @param excludeUserId 当前登录用户 id（排除自己）
     */
    fun sendChangeContactCode(contactIdRaw: String, excludeUserId: Long): SendCodeVO {
        val contactId = contactIdRaw.trim()
        val (contactType, column) = detectContact(contactId)

        // 占用校验：不能被其他账号绑定
        val occupied = userMapper.selectOne(
            QueryWrapper<SysUserEntity>().eq(column, contactId).ne("id", excludeUserId)
        )
        if (occupied != null) {
            throw RuntimeException("该手机号/邮箱已被其他账号占用")
        }
        val channelType = if (contactType == VerifyCodeEntity.ContactType.PHONE) "ChangePhone" else "ChangeEmail"
        return issueCode(contactId, contactType, channelType)
    }

    private fun detectContact(contactId: String): Pair<VerifyCodeEntity.ContactType, String> {
        val isPhone = ContactUtil.isValidPhone(contactId)
        val isEmail = ContactUtil.isValidEmail(contactId)
        if (!isPhone && !isEmail) {
            throw RuntimeException("无效的手机号/邮箱")
        }
        val contactType = if (isPhone) VerifyCodeEntity.ContactType.PHONE else VerifyCodeEntity.ContactType.EMAIL
        return contactType to contactType.value
    }

    /**
     * 公共发送核心：冷却(SET NX) + 每日上限 + 生成验证码 + Redis 权威存储 + 渠道发送 + audit 落库。
     */
    private fun issueCode(
        contactId: String,
        contactType: VerifyCodeEntity.ContactType,
        channelType: String
    ): SendCodeVO {
        val isPhone = contactType == VerifyCodeEntity.ContactType.PHONE
        val column = contactType.value

        val expireMs = expireMs()
        val resendSec = resendSeconds()
        val dailyLimit = dailyLimit()

        // 3. 重发间隔冷却（SET NX）
        val coolKey = "$KEY_COOL$column:$contactId"
        val absent = stringRedisTemplate.opsForValue()
            .setIfAbsent(coolKey, "1", Duration.ofSeconds(resendSec))
        if (absent != true) {
            val remain = stringRedisTemplate.getExpire(coolKey, TimeUnit.SECONDS).coerceAtLeast(1)
            throw RuntimeException("请求过于频繁，请 $remain 秒后重试")
        }

        // 4. 每日发送上限（INCR，按天计数）
        val day = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val dailyKey = "$KEY_DAILY$column:$contactId:$day"
        val count = stringRedisTemplate.opsForValue().increment(dailyKey) ?: 1
        if (count == 1L) {
            stringRedisTemplate.expire(dailyKey, Duration.ofSeconds(86400))
        }
        if (count > dailyLimit) {
            throw RuntimeException("今日验证码发送次数已达上限，请明日再试")
        }

        // 5. 生成数字验证码
        val len = codeLength().coerceIn(4, 8)
        val code = StringUtil.generateRandomString(len, "0123456789")
        val verifyId = UUID.randomUUID().toString().replace("-", "")

        // 6. 写入 Redis（权威存储，一次性 + TTL）
        val data = VerifyData(contact = contactId, type = contactType.name, code = code)
        stringRedisTemplate.opsForValue()
            .set("$KEY_CODE$verifyId", objectMapper.writeValueAsString(data), Duration.ofMillis(expireMs))

        // 7. 发送渠道：按渠道独立判定是否正式发送（短信看 sms.enabled，邮件看 ses.enabled）
        val effLogOnly = logOnly() || if (isPhone) !smsEnabled() else !sesEnabled()
        val channel: String
        if (effLogOnly) {
            channel = "log-only"
            log.info("[verify-code log-only] contact={} type={} code={}", contactId, contactType.name, code)
        } else {
            channel = if (isPhone) "sms" else "ses"
            if (isPhone) {
                sendSmsByType(contactId, code, channelType)
            } else {
                sendSesByType(contactId, code, channelType)
            }
        }

        // 8. 审计落库（不参与鉴权判定）
        runCatching {
            verifyCodeMapper.insert(
                VerifyCodeEntity(
                    contactId = contactId,
                    code = passwordEncoder.encode("[$channel]$code") ?: "",
                    contactType = contactType,
                    createTime = LocalDateTime.now(),
                    expireTime = LocalDateTime.now().plusMinutes(expireMs / 60000 + 1)
                )
            )
        }

        return SendCodeVO(
            verifyId = verifyId,
            devCode = if (effLogOnly) code else null,
            expireSeconds = expireMs / 1000,
            resendIntervalSeconds = resendSec
        )
    }

    private fun sendSmsByType(phone: String, code: String, type: String) {
        when (type) {
            "Login" -> smsSenderService.sendLoginCode(phone, code)
            "Register" -> smsSenderService.sendRegisterCode(phone, code)
            "ChangePassword" -> smsSenderService.sendChangePasswordCode(phone, code)
            "ChangePhone" -> smsSenderService.sendChangePhoneCode(phone, code)
            "ChangeEmail" -> smsSenderService.sendChangeEmailCode(phone, code)
            else -> throw RuntimeException("不支持的验证码类型：$type")
        }
    }

    private fun sendSesByType(mail: String, code: String, type: String) {
        when (type) {
            "Login" -> sesSenderService.sendLoginCode(mail, code)
            "Register" -> sesSenderService.sendRegisterCode(mail, code)
            "ChangePassword" -> sesSenderService.sendChangePasswordCode(mail, code)
            "ChangePhone" -> sesSenderService.sendChangePhoneCode(mail, code)
            "ChangeEmail" -> sesSenderService.sendChangeEmailCode(mail, code)
            else -> throw RuntimeException("不支持的验证码类型：$type")
        }
    }

    // ---------------- 校验 ----------------

    fun verifyCode(verifyId: String, code: String): VerifiedContact {
        val codeKey = "$KEY_CODE$verifyId"
        val raw = stringRedisTemplate.opsForValue().get(codeKey)
            ?: throw RuntimeException("验证码不存在或已过期")

        val data = runCatching { objectMapper.readValue(raw, VerifyData::class.java) }
            .getOrElse { throw RuntimeException("验证码不存在或已过期") }

        // 1. 错误次数上限
        val errKey = "$KEY_ERR$verifyId"
        val errCount = (stringRedisTemplate.opsForValue().get(errKey)?.toLongOrNull()) ?: 0L
        if (errCount >= maxErrorTimes()) {
            stringRedisTemplate.delete(codeKey)
            stringRedisTemplate.delete(errKey)
            throw RuntimeException("错误次数过多，请重新获取验证码")
        }

        // 2. 比对
        if (code != data.code) {
            val newErr = stringRedisTemplate.opsForValue().increment(errKey) ?: 1
            if (newErr == 1L) {
                stringRedisTemplate.expire(errKey, Duration.ofMillis(expireMs()))
            }
            throw RuntimeException("验证码错误")
        }

        // 3. 一次性：校验通过立即删除
        stringRedisTemplate.delete(codeKey)
        stringRedisTemplate.delete(errKey)

        val contactType = if (data.type == VerifyCodeEntity.ContactType.PHONE.name) {
            VerifyCodeEntity.ContactType.PHONE
        } else {
            VerifyCodeEntity.ContactType.EMAIL
        }
        return VerifiedContact(contactId = data.contact, contactType = contactType)
    }
}
