package com.soofashion.mpts.module.sign.service

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper
import com.soofashion.mpts.common.util.AESUtil
import com.soofashion.mpts.common.util.RedisUtil
import com.soofashion.mpts.common.util.StringUtil
import com.soofashion.mpts.module.sign.dao.AppSecretMapper
import com.soofashion.mpts.module.sign.entity.AppSecretEntity
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.system.vo.AppSecretVO
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

@Service
class AppSecretService(
    private val appSecretMapper: AppSecretMapper,
    private val redisUtil: RedisUtil,
    private val aesUtil: AESUtil,
    private val sysConfigService: SysConfigService
) {
    // Redis 前缀
    private val storagePrefix get() = sysConfigService.getValue("sign.redis.prefix")
    // Redis 缓存过期时间（建议 < 密钥过期时间）
    private val cacheHours get() = sysConfigService.getLong("sign.redis.expire.hours", 2)
    // 密钥默认有效时长：24小时（可配置）
    private val secretExpireHours get() = sysConfigService.getLong("sign.secret.expire.hours", 24)

    /**
     * 生成带 24h 过期时间的密钥
     */
    fun generateSecretKey(): AppSecretVO {
        val appId = StringUtil.generateRandomString(16)
        val appSecret = StringUtil.generateRandomString(32)
        val encryptedSecret = aesUtil.encrypt(appSecret)

        // 计算过期时间：当前 + 24h
        val expireTime = LocalDateTime.now().plusHours(secretExpireHours)

        val entity = AppSecretEntity(
            appId = appId,
            appSecret = encryptedSecret,
            enabled = 1,
            secretVersion = 1,
            expireTime = expireTime  // 自动设置24h过期
        )
        appSecretMapper.insert(entity)
        redisUtil.set("$storagePrefix$appId", entity, cacheHours, TimeUnit.HOURS)

        return AppSecretVO.from(entity)
    }

    /**
     * 根据appId查询（自动校验：启用 + 未过期）
     */
    fun getByAppId(appId: String): AppSecretEntity {
        val key = "$storagePrefix$appId"
        val cached = redisUtil.get(key) as? AppSecretEntity

        if (cached != null) {
            checkSecretStatus(cached)  // 缓存也校验过期
            return cached.copy(appSecret = aesUtil.decrypt(cached.appSecret!!))
        }

        // 查库
        val dbData = appSecretMapper.selectOne(
            QueryWrapper<AppSecretEntity>()
                .eq("app_id", appId)
        ) ?: throw IllegalArgumentException("非法appId：$appId")

        // 核心：校验启用状态 + 是否过期
        checkSecretStatus(dbData)

        // 回写缓存
        redisUtil.set(key, dbData, cacheHours, TimeUnit.HOURS)

        // 与缓存路径一致：库中密文需解密后返回
        return dbData.copy(appSecret = aesUtil.decrypt(dbData.appSecret!!))
    }

    /**
     * 统一校验：密钥必须启用 + 未过期
     */
    private fun checkSecretStatus(entity: AppSecretEntity) {
        // 1. 未启用直接拒绝
        if (entity.enabled != 1) {
            throw IllegalArgumentException("appId已禁用：${entity.appId}")
        }
        // 2. 有过期时间 && 已过期 → 拒绝
        val now = LocalDateTime.now()
        entity.expireTime?.let { expireTime ->
            if (now.isAfter(expireTime)) {
                throw IllegalArgumentException("appId已过期：${entity.appId}，过期时间：$expireTime")
            }
        }
    }

    // ====================== 扩展方法：支持过期管理 ======================

    /**
     * 手动续期：延长 N 小时（默认再续24h）
     */
    fun renewExpireTime(appId: String, hours: Long = secretExpireHours) {
        val newExpireTime = LocalDateTime.now().plusHours(hours)
        appSecretMapper.update(
            LambdaUpdateWrapper<AppSecretEntity>()
                .eq(AppSecretEntity::appId, appId)
                .set(AppSecretEntity::expireTime, newExpireTime)
        )
        redisUtil.delete("$storagePrefix$appId")
    }

    /**
     * 立即过期（强制失效）
     */
    fun forceExpire(appId: String) {
        appSecretMapper.update(
            LambdaUpdateWrapper<AppSecretEntity>()
                .eq(AppSecretEntity::appId, appId)
                .set(AppSecretEntity::expireTime, LocalDateTime.now())
        )
        redisUtil.delete("$storagePrefix$appId")
    }

    /**
     * 设置永久有效
     */
    fun setPermanent(appId: String) {
        appSecretMapper.update(
            LambdaUpdateWrapper<AppSecretEntity>()
                .eq(AppSecretEntity::appId, appId)
                .set(AppSecretEntity::expireTime, null)
        )
        redisUtil.delete("$storagePrefix$appId")
    }

    // ====================== 原有方法优化 ======================

    fun add(appId: String, appSecret: String, version: Int = 1, expireHours: Long? = null) {
        val exist = appSecretMapper.selectOne(
            LambdaQueryWrapper<AppSecretEntity>().eq(AppSecretEntity::appId, appId)
        )
        if (exist != null) throw IllegalArgumentException("appId已存在：$appId")

        val expireTime = expireHours?.let { LocalDateTime.now().plusHours(it) }
        val encrypted = aesUtil.encrypt(appSecret)

        val entity = AppSecretEntity(
            appId = appId,
            appSecret = encrypted,
            enabled = 1,
            secretVersion = version,
            expireTime = expireTime
        )
        appSecretMapper.insert(entity)
        redisUtil.delete("$storagePrefix$appId")
    }

    fun updateSecret(appId: String, newSecret: String) {
        val encrypted = aesUtil.encrypt(newSecret)
        appSecretMapper.update(
            LambdaUpdateWrapper<AppSecretEntity>()
                .eq(AppSecretEntity::appId, appId)
                .set(AppSecretEntity::appSecret, encrypted)
        )
        redisUtil.delete("$storagePrefix$appId")
    }

    fun disable(appId: String) {
        appSecretMapper.update(
            LambdaUpdateWrapper<AppSecretEntity>()
                .eq(AppSecretEntity::appId, appId)
                .set(AppSecretEntity::enabled, 0)
        )
        redisUtil.delete("$storagePrefix$appId")
    }

    fun enable(appId: String) {
        appSecretMapper.update(
            LambdaUpdateWrapper<AppSecretEntity>()
                .eq(AppSecretEntity::appId, appId)
                .set(AppSecretEntity::enabled, 1)
        )
        redisUtil.delete("$storagePrefix$appId")
    }

    fun delete(appId: String) {
        appSecretMapper.delete(
            LambdaQueryWrapper<AppSecretEntity>().eq(AppSecretEntity::appId, appId)
        )
        redisUtil.delete("$storagePrefix$appId")
    }

    fun refreshCache(appId: String) {
        redisUtil.delete("$storagePrefix$appId")
    }
}