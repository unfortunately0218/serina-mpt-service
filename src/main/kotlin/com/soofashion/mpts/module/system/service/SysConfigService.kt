package com.soofashion.mpts.module.system.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.common.config.ConfigSecretCipher
import com.soofashion.mpts.common.util.RedisUtil
import com.soofashion.mpts.module.system.dao.SysConfigMapper
import com.soofashion.mpts.module.system.entity.SysConfigEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Service
class SysConfigService(
    private val sysConfigMapper: SysConfigMapper,
    private val redisUtil: RedisUtil,
    private val secretCipher: ConfigSecretCipher
) {
    private val defaultPrefix = "sys:config:"
    private val defaultSeconds = 300L // 缓存5分钟

    /** 进程内短缓存：避免高频读取（如批量解析图片 URL）反复访问远程 Redis */
    private data class LocalEntry(val value: String, val expireAt: Long)
    private val localCache = ConcurrentHashMap<String, LocalEntry>()
    private val localTtlMs = 60_000L

    fun getValue(key: String, default: String = ""): String {
        val now = System.currentTimeMillis()
        localCache[key]?.let { if (it.expireAt > now) return it.value }

        val cacheKey = "$defaultPrefix$key"
        val cache = redisUtil.get(cacheKey) as? String
        if (cache != null) {
            // Redis 存密文，进程内缓存明文；历史明文值解密时原样返回
            val value = secretCipher.decrypt(cache)
            localCache[key] = LocalEntry(value, now + localTtlMs)
            return value
        }

        val config = sysConfigMapper.selectOne(
            QueryWrapper<SysConfigEntity>().eq("config_key", key)
        ) ?: run {
            localCache[key] = LocalEntry(default, now + localTtlMs)
            return default
        }

        val raw = config.configValue ?: default
        val value = secretCipher.decrypt(raw)
        redisUtil.set(cacheKey, raw, defaultSeconds, TimeUnit.SECONDS)
        localCache[key] = LocalEntry(value, now + localTtlMs)
        return value
    }

    fun getLong(key: String, default: Long = 0): Long {
        return getValue(key).toLongOrNull() ?: default
    }

    fun refreshCache(key: String) {
        localCache.remove(key)
        redisUtil.delete("$defaultPrefix$key")
    }

    /**
     * 清空指定前缀的配置值（保留配置行），并同步失效缓存。
     */
    fun clearByPrefix(prefix: String) {
        val keys = sysConfigMapper.selectList(
            QueryWrapper<SysConfigEntity>().likeRight("config_key", prefix).select("config_key")
        ).mapNotNull { it.configKey }
        if (keys.isEmpty()) return
        sysConfigMapper.update(
            SysConfigEntity().apply { configValue = "" },
            QueryWrapper<SysConfigEntity>().likeRight("config_key", prefix)
        )
        keys.forEach { refreshCache(it) }
    }

    fun setValue(key: String, value: Any) {
        sysConfigMapper.update(
            SysConfigEntity().apply { configValue = secretCipher.protect(key, value.toString()) },
            QueryWrapper<SysConfigEntity>().eq("config_key", key)
        )
        refreshCache(key)
    }

    /**
     * 批量写入配置：key 不存在则新增。重复 key 以最后一次为准。
     */
    @Transactional
    fun upsertValues(values: List<Pair<String, String>>) {
        val entries = values.associate { it.first to secretCipher.protect(it.first, it.second) }
        if (entries.isEmpty()) return
        val existing = sysConfigMapper.selectList(
            QueryWrapper<SysConfigEntity>().`in`("config_key", entries.keys)
        ).mapNotNull { it.configKey }.toSet()
        entries.forEach { (key, value) ->
            if (key in existing) {
                sysConfigMapper.update(
                    SysConfigEntity().apply { configValue = value },
                    QueryWrapper<SysConfigEntity>().eq("config_key", key)
                )
            } else {
                sysConfigMapper.insert(
                    SysConfigEntity(configKey = key, configValue = value, remark = "用户自定义配置项")
                )
            }
            refreshCache(key)
        }
    }
}