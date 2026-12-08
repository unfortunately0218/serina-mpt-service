package com.soofashion.mpts.module.user.service

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.common.util.ContactUtil
import com.soofashion.mpts.common.util.CookieUtil
import com.soofashion.mpts.common.util.EncryptUtil
import com.soofashion.mpts.common.util.JwtUtil
import com.soofashion.mpts.common.util.RedisUtil
import com.soofashion.mpts.common.util.StringUtil
import com.soofashion.mpts.common.util.WebTypeUtil
import com.soofashion.mpts.module.system.service.OperationLogService
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.dao.RsaKeyPairMapper
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.entity.RsaKeyPairEntity
import com.soofashion.mpts.module.user.entity.SysUserEntity
import com.soofashion.mpts.module.user.vo.LoginTokenVo
import com.soofashion.mpts.module.user.vo.SendCodeVO
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

@Service
class LoginService(
    private val userMapper: SysUserMapper,
    private val rsaKeyMapper: RsaKeyPairMapper,
    private val encryptUtil: EncryptUtil,
    private val redisUtil: RedisUtil,
    private val stringRedisTemplate: StringRedisTemplate,
    private val sysConfigService: SysConfigService,
    private val webTypeUtil: WebTypeUtil,
    private val jwtUtil: JwtUtil,
    private val verifyCodeService: VerifyCodeService,
    private val operationLogService: OperationLogService,
    @param:Value("\${spring.profiles.active}") private val profile: String
) {

    companion object {
        /** 密码登录：同一账号连续失败上限与统计/锁定时长 */
        private const val MAX_PASSWORD_FAILS = 5L
        private const val PASSWORD_FAIL_WINDOW_MINUTES = 15L
    }

    private fun failKey(account: String) = "login:pwd:fail:${account.trim().lowercase().take(64)}"

    private fun lockKey(account: String) = "login:pwd:lock:${account.trim().lowercase().take(64)}"

    private fun assertNotLocked(account: String) {
        val key = lockKey(account)
        if (stringRedisTemplate.hasKey(key) == true) {
            val seconds = stringRedisTemplate.getExpire(key, TimeUnit.SECONDS).coerceAtLeast(1)
            val minutes = ((seconds + 59) / 60).coerceAtLeast(1)
            throw RuntimeException("密码错误次数过多，请 $minutes 分钟后再试")
        }
    }

    private fun recordPasswordFailure(account: String) {
        val key = failKey(account)
        val count = stringRedisTemplate.opsForValue().increment(key) ?: 1L
        if (count == 1L) {
            stringRedisTemplate.expire(key, Duration.ofMinutes(PASSWORD_FAIL_WINDOW_MINUTES))
        }
        if (count >= MAX_PASSWORD_FAILS) {
            stringRedisTemplate.opsForValue().set(
                lockKey(account), "1", Duration.ofMinutes(PASSWORD_FAIL_WINDOW_MINUTES)
            )
            stringRedisTemplate.delete(key)
        }
    }

    private fun clearPasswordFailures(account: String) {
        stringRedisTemplate.delete(failKey(account))
    }

    /**
     * 生成RSA密钥：
     * @return RSA公钥
     */
    fun getPublicKey(): String {
        // 获取RSA密钥过期时间
        val rsaExpireMinutes = sysConfigService.getValue("rsa.expire.ms")

        // 生成密钥
        val (publicKey, privateKey) = encryptUtil.generateRsaKey()
        val expireTime = LocalDateTime.now().plusMinutes(rsaExpireMinutes.toLong())

        // 1. 存入 MySQL（持久化）
        val rsa = RsaKeyPairEntity(
            publicKey = publicKey,
            privateKey = privateKey,
            expireTime = expireTime
        )
        rsaKeyMapper.insert(rsa)

        // 2. 存入 Redis（缓存加速）
        redisUtil.set(
            "rsa:$publicKey",
            privateKey,
            rsaExpireMinutes.toLong(),
            TimeUnit.MINUTES
        )

        return publicKey
    }

    // 销毁密钥：删Redis + 标记MySQL已使用
    private fun destroyRsaKey(publicKey: String) {
        redisUtil.delete("rsa:$publicKey")
        rsaKeyMapper.update(
            UpdateWrapper<RsaKeyPairEntity>()
                .eq("public_key", publicKey)
                .set("used", true)
        )
    }

    // 从MySQL获取私钥
    private fun getPrivateKeyFromDb(publicKey: String): String? {
        val rsa = rsaKeyMapper.selectOne(
            QueryWrapper<RsaKeyPairEntity>()
                .eq("public_key", publicKey)
                .gt("expire_time", LocalDateTime.now())
                .eq("used", false)
        )
        return rsa?.privateKey
    }

    /**
     * AES解密
     */
    fun getAesKey(encryptAesKey: String, publicKey: String): String {
        // 获取 RSA 私钥
        val privateKey = redisUtil.get("rsa:$publicKey") as String?
            ?: getPrivateKeyFromDb(publicKey)
            ?: throw RuntimeException("公钥已过期或不存在")

        // 用 RSA私钥 解密出 AES密钥（正确流程）
        return encryptUtil.rsaDecrypt(privateKey, encryptAesKey)
    }

    /**
     * 生成登录令牌
     * @param username 用户名
     * @param isBackend 是否是后台端
     * @return 登录令牌
     */
    fun generateToken(username: String, isBackend: Boolean = false): LoginTokenVo {
        val refreshToken = jwtUtil.genRefreshToken(username, isBackend)
        val accessToken = jwtUtil.genAccessToken(username)

        return LoginTokenVo(
            refreshToken = refreshToken,
            accessToken = accessToken,
            expireAt = jwtUtil.getExpireAt(refreshToken),
            accessExpireAt = jwtUtil.accessTokenExpire + System.currentTimeMillis(),
            backendTag = isBackend
        )
    }

    /**
     * 密码登录
     * @param encryptAccount 加密后的账号
     * @param encryptPassword 加密后的密码
     * @param encryptAesKey 加密后的AES密钥
     * @param publicKey RSA公钥
     * @param origin 请求来源
     * @return 登录令牌
     */
    fun loginByPwd(
        encryptAccount: String,
        encryptPassword: String,
        encryptAesKey: String,
        publicKey: String,
        origin: String?
    ): LoginTokenVo {
        val isBackend = webTypeUtil.isBackend(origin)

        // AES密钥
        val aesKey = getAesKey(encryptAesKey, publicKey)

        // 用 AES密钥 解密账号密码
        val account = encryptUtil.aesDecrypt(aesKey, encryptAccount)
        val password = encryptUtil.aesDecrypt(aesKey, encryptPassword)

        assertNotLocked(account)

        return try {
            // 校验用户：可用 用户名/手机号/邮箱
            val user = userMapper.selectOne(
                QueryWrapper<SysUserEntity>()
                    .eq("username", account)
                    .or()
                    .eq("phone", account)
                    .or()
                    .eq("email", account)
            ) ?: if (!isBackend && ContactUtil.isValidPhone(account)) {
                addUser(account, password)
            } else {
                throw RuntimeException("账号或密码不正确")
            }

            // 校验密码
            if (!encryptUtil.bcryptMatch(password, user.password)) {
                throw RuntimeException("账号或密码不正确")
            }

            // 销毁密钥
            destroyRsaKey(publicKey)
            clearPasswordFailures(account)

            // 生成并返回令牌
            val token = generateToken(user.username, isBackend)
            operationLogService.recordAuth(user.id, user.username, "密码登录", true)
            token
        } catch (e: Exception) {
            recordPasswordFailure(account)
            operationLogService.recordAuth(null, account, "密码登录", false, e.message)
            throw e
        }
    }

    /**
     * 发送验证码（不销毁公钥以保证前端可以用于验证码登录）
     * @param contactId 联系方式（密文）
     */
    fun sendCode(
        contactId: String,
        encryptAesKey: String,
        publicKey: String
    ): SendCodeVO {
        // AES密钥
        val aesKey = getAesKey(encryptAesKey, publicKey)

        // AES解密联系方式
        val contactId = encryptUtil.aesDecrypt(aesKey, contactId)

        // 发送验证码
        return verifyCodeService.sendVerifyCode(contactId)
    }

    /**
     * 验证码登录
     * @param id 加密后的验证ID
     * @param verifyCode 加密后的验证码
     * @param encryptAesKey 加密后的AES密钥
     * @param publicKey RSA公钥
     * @param origin 请求来源
     */
    fun loginByCode(
        id: String,
        verifyCode: String,
        encryptAesKey: String,
        publicKey: String,
        origin: String?
    ): LoginTokenVo {
        val isBackend = webTypeUtil.isBackend(origin)

        // AES密钥
        val aesKey = getAesKey(encryptAesKey, publicKey)

        // AES解密验证ID和验证码
        val verifyId = encryptUtil.aesDecrypt(aesKey, id)
        val code = encryptUtil.aesDecrypt(aesKey, verifyCode)

        return try {
            val verified = verifyCodeService.verifyCode(verifyId, code)

            // 后台管理端：发送前已做绑定校验，这里仅二次确认用户存在，绝不自动注册
            val user = userMapper.selectOne(
                QueryWrapper<SysUserEntity>()
                    .eq(verified.contactType.value, verified.contactId)
            ) ?: throw RuntimeException("账号不存在")

            destroyRsaKey(publicKey)

            val token = generateToken(user.username, isBackend)
            operationLogService.recordAuth(user.id, user.username, "验证码登录", true)
            token
        } catch (e: Exception) {
            operationLogService.recordAuth(null, null, "验证码登录", false, e.message)
            throw e
        }
    }

    /**
     * 创建用户（密码BCrypt加密）
     * @param phone 手机号
     * @param password 密码（可选，默认随机生成）
     * @throws RuntimeException
     * @return 用户信息
     */
    fun addUser(phone: String, password: String? = null): SysUserEntity {
        // 生成随机用户名
        val username = "user-" + StringUtil.generateRandomString(9)

        // 获取或者生成密码
        val password = password ?: StringUtil.generateRandomString(12)

        // 密码加密
        val pwd = encryptUtil.bcryptEncrypt(password)
        if (pwd.isNullOrEmpty()) throw RuntimeException("密码加密失败")

        // 创建用户
        userMapper.insert(SysUserEntity(username = username, password = pwd, phone = phone))

        // 返回用户
        return userMapper.selectOne(LambdaQueryWrapper<SysUserEntity>().eq(SysUserEntity::username, phone))!!
    }

    /**
     * 设置登录Cookie
     * @param info 登录令牌
     * @param response 响应
     */
    fun setTokenCookie(info: LoginTokenVo, response: HttpServletResponse) {
        val now = System.currentTimeMillis()

        // 1. 设置刷新令牌 Cookie（HttpOnly，长有效期）
        CookieUtil.addCookie(
            response = response,
            name = "refresh_token",
            value = info.refreshToken,
            maxAge = ((info.expireAt - now) / 1000).toInt(),
            secure = profile == "prod"
        )

        // 2. 设置访问令牌 Cookie（HttpOnly，短有效期）
        CookieUtil.addCookie(
            response = response,
            name = "access_token",
            value = info.accessToken,
            maxAge = ((info.accessExpireAt - now) / 1000).toInt(),
            secure = profile == "prod"
        )
    }

    /**
     * 清除登录令牌
     */
    fun clearTokenCookie(response: HttpServletResponse) {
        CookieUtil.deleteCookie(response, "refresh_token")
        CookieUtil.deleteCookie(response, "access_token")
    }

    /**
     * 刷新访问令牌
     * @param refreshToken 刷新令牌
     */
    fun refreshToken(refreshToken: String): LoginTokenVo {
        // 校验刷新令牌类型，访问令牌不能用于续期
        if (jwtUtil.getTokenType(refreshToken) != "refresh") {
            throw RuntimeException("登录状态已失效，请重新登录")
        }
        val username = jwtUtil.getUsernameFromToken(refreshToken)

        // 获取新访问令牌
        val accessToken = jwtUtil.genAccessToken(username)

        // 返回令牌
        return LoginTokenVo(
            refreshToken = refreshToken,
            accessToken = accessToken,
            expireAt = jwtUtil.getExpireAt(refreshToken),
            accessExpireAt = jwtUtil.accessTokenExpire + System.currentTimeMillis()
        )
    }
}