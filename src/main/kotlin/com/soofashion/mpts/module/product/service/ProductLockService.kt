package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductExclusiveMapper
import com.soofashion.mpts.module.product.dao.ProductLockPlatformGrantMapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductReservedMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductExclusiveEntity
import com.soofashion.mpts.module.product.entity.ProductLockPlatformGrantEntity
import com.soofashion.mpts.module.product.entity.ProductReservedEntity
import com.soofashion.mpts.module.product.vo.ProductLockBatchFailVO
import com.soofashion.mpts.module.product.vo.ProductLockBatchResultVO
import com.soofashion.mpts.module.product.vo.ProductLockGrantVO
import com.soofashion.mpts.module.product.vo.ProductLockPlatformVO
import com.soofashion.mpts.module.product.vo.ProductLockTagVO
import com.soofashion.mpts.module.product.vo.ProductLockVO
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 独占款 / 保留款
 *
 * 规则：
 * - 一个款只能有一个独占标签（全局唯一），但可以有多个保留标签（不同用户各一个）；
 * - 一个用户对同一个款只能设置一个保留标签；
 * - 平台只能由拥有「分配用户角色」权限的管理员在用户管理页指定，用户不能自行选择；
 * - 一个用户至多被授权一个平台，且独占与保留共用该授权；
 * - 未被授权平台的用户不能设置任何独占 / 保留标签；超级管理员不受此限制；
 * - 只能使用系统预设平台名称，不能自行输入；
 * - 只能删除自己设置的独占/保留标签；
 * - 设置了独占/保留的款不允许删除；
 * - 独占平台不是爱库存时，不允许上传到爱库存。
 */
@Service
class ProductLockService(
    private val productMapper: ProductMapper,
    private val exclusiveMapper: ProductExclusiveMapper,
    private val reservedMapper: ProductReservedMapper,
    private val grantMapper: ProductLockPlatformGrantMapper
) {

    /**
     * 平台选项：超管可选全部预设平台；普通用户只能用被授权的平台，未授权则 canSet=false。
     */
    fun platformOptions(username: String, isSuperAdmin: Boolean): ProductLockPlatformVO {
        if (isSuperAdmin) {
            return ProductLockPlatformVO(
                platforms = PLATFORMS,
                lockedPlatform = null,
                canSet = true,
                superAdmin = true
            )
        }
        val granted = grantOf(username)
        return ProductLockPlatformVO(
            platforms = if (granted == null) emptyList() else listOf(granted),
            lockedPlatform = granted,
            canSet = granted != null,
            superAdmin = false
        )
    }

    /** 当前用户被授权的平台，未授权返回 null */
    fun grantOf(username: String): String? {
        val grant = grantMapper.selectOne(
            QueryWrapper<ProductLockPlatformGrantEntity>().eq("username", username)
        ) ?: return null
        return grant.platform.ifBlank { null }
    }

    /** 全部授权记录（用户管理页展示） */
    fun grants(): List<ProductLockGrantVO> {
        return grantMapper.selectList(
            QueryWrapper<ProductLockPlatformGrantEntity>().orderByDesc("update_time")
        ).map {
            ProductLockGrantVO(
                username = it.username,
                platform = it.platform,
                grantor = it.grantor,
                updateTime = it.updateTime
            )
        }
    }

    /**
     * 管理员给用户指定平台；platform 为空表示取消授权。
     */
    @Transactional
    fun grantPlatform(username: String, platform: String?, grantor: String) {
        val target = username.trim()
        if (target.isEmpty()) throw IllegalArgumentException("账号不能为空")
        val exist = grantMapper.selectOne(
            QueryWrapper<ProductLockPlatformGrantEntity>().eq("username", target)
        )
        val name = platform?.trim().orEmpty()
        if (name.isEmpty()) {
            if (exist != null) grantMapper.deleteById(exist.id)
            return
        }
        if (name !in PLATFORMS) {
            throw IllegalArgumentException("平台「$name」不是系统预设平台，只能选择：${PLATFORMS.joinToString("、")}")
        }
        val now = LocalDateTime.now()
        if (exist == null) {
            grantMapper.insert(
                ProductLockPlatformGrantEntity(
                    username = target,
                    platform = name,
                    grantor = grantor,
                    createTime = now,
                    updateTime = now
                )
            )
        } else {
            exist.platform = name
            exist.grantor = grantor
            exist.updateTime = now
            grantMapper.updateById(exist)
        }
    }

    /**
     * 按款号批量取独占/保留标签（商品列表展示）。
     */
    fun mapByOsns(osns: Collection<String>): Map<String, ProductLockVO> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        val exclusives = codes.chunked(QUERY_BATCH).flatMap { batch ->
            exclusiveMapper.selectList(QueryWrapper<ProductExclusiveEntity>().`in`("osn", batch))
        }.associateBy { it.osn }
        val reserveds = codes.chunked(QUERY_BATCH).flatMap { batch ->
            reservedMapper.selectList(QueryWrapper<ProductReservedEntity>().`in`("osn", batch))
        }.groupBy { it.osn }

        return codes.associateWith { code ->
            ProductLockVO(
                exclusive = exclusives[code]?.let {
                    ProductLockTagVO(KIND_EXCLUSIVE, it.platform, it.creator, it.createTime)
                },
                reserved = reserveds[code].orEmpty()
                    .sortedBy { it.createTime }
                    .map { ProductLockTagVO(KIND_RESERVED, it.platform, it.creator, it.createTime) }
            )
        }
    }

    /**
     * 设置独占款：一个款只有一个独占标签，别人已设置则拒绝。
     */
    @Transactional
    fun setExclusive(osn: String, platform: String, username: String, isSuperAdmin: Boolean) {
        val code = requireProduct(osn)
        val name = resolvePlatform(platform, username, isSuperAdmin)
        val exist = exclusiveMapper.selectOne(
            QueryWrapper<ProductExclusiveEntity>().eq("osn", code)
        )
        if (exist != null && exist.creator != username) {
            throw IllegalArgumentException(
                "该款已由「${exist.creator}」设为${exist.platform}独占款，不能再设置独占"
            )
        }
        val now = LocalDateTime.now()
        if (exist == null) {
            exclusiveMapper.insert(
                ProductExclusiveEntity(
                    osn = code,
                    platform = name,
                    creator = username,
                    createTime = now,
                    updateTime = now
                )
            )
        } else {
            exist.platform = name
            exist.updateTime = now
            exclusiveMapper.updateById(exist)
        }
    }

    /**
     * 取消独占款：只能删除自己设置的。
     */
    @Transactional
    fun cancelExclusive(osn: String, username: String) {
        val code = osn.trim()
        if (code.isEmpty()) throw IllegalArgumentException("款号不能为空")
        val exist = exclusiveMapper.selectOne(
            QueryWrapper<ProductExclusiveEntity>().eq("osn", code)
        ) ?: return
        if (exist.creator != username) {
            throw IllegalArgumentException("不能删除「${exist.creator}」设置的独占标签")
        }
        exclusiveMapper.deleteById(exist.id)
    }

    /**
     * 设置保留款：同一用户对同一款只保留一条（重复设置即修改平台）。
     */
    @Transactional
    fun setReserved(osn: String, platform: String, username: String, isSuperAdmin: Boolean) {
        val code = requireProduct(osn)
        val name = resolvePlatform(platform, username, isSuperAdmin)
        val exist = reservedMapper.selectOne(
            QueryWrapper<ProductReservedEntity>().eq("osn", code).eq("creator", username)
        )
        val now = LocalDateTime.now()
        if (exist == null) {
            reservedMapper.insert(
                ProductReservedEntity(
                    osn = code,
                    platform = name,
                    creator = username,
                    createTime = now,
                    updateTime = now
                )
            )
        } else {
            exist.platform = name
            exist.updateTime = now
            reservedMapper.updateById(exist)
        }
    }

    /**
     * 取消保留款：只能删除自己设置的。
     */
    @Transactional
    fun cancelReserved(osn: String, username: String) {
        val code = osn.trim()
        if (code.isEmpty()) throw IllegalArgumentException("款号不能为空")
        reservedMapper.delete(
            QueryWrapper<ProductReservedEntity>().eq("osn", code).eq("creator", username)
        )
    }

    /**
     * 批量设置独占 / 保留：逐条独立执行，单条失败不影响其余款。
     */
    fun batchSet(
        osns: Collection<String>,
        kind: String,
        platform: String,
        action: String,
        username: String,
        isSuperAdmin: Boolean
    ): ProductLockBatchResultVO {
        if (kind != KIND_EXCLUSIVE && kind != KIND_RESERVED) {
            throw IllegalArgumentException("标签类型只能是独占或保留")
        }
        if (action != ACTION_SET && action != ACTION_REMOVE) {
            throw IllegalArgumentException("操作只能是设置或移除")
        }
        val codes = osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (codes.isEmpty()) throw IllegalArgumentException("请先选择商品")
        val removing = action == ACTION_REMOVE
        // 设置时先校验平台授权，避免逐条重复报错；移除不需要平台
        if (!removing) resolvePlatform(platform, username, isSuperAdmin)
        val failures = mutableListOf<ProductLockBatchFailVO>()
        var success = 0
        for (code in codes) {
            try {
                if (removing) {
                    if (kind == KIND_EXCLUSIVE) cancelExclusive(code, username)
                    else cancelReserved(code, username)
                } else if (kind == KIND_EXCLUSIVE) {
                    setExclusive(code, platform, username, isSuperAdmin)
                } else {
                    setReserved(code, platform, username, isSuperAdmin)
                }
                success++
            } catch (e: Exception) {
                failures += ProductLockBatchFailVO(code, e.message ?: if (removing) "移除失败" else "设置失败")
            }
        }
        return ProductLockBatchResultVO(success, failures)
    }

    /**
     * 删除商品前的校验：设置了独占或保留的款不允许删除。
     */
    fun assertDeletable(osns: Collection<String>) {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return
        val blocked = buildSet {
            exclusiveMapper.selectList(
                QueryWrapper<ProductExclusiveEntity>().select("osn").`in`("osn", codes)
            ).forEach { add(it.osn) }
            reservedMapper.selectList(
                QueryWrapper<ProductReservedEntity>().select("osn").`in`("osn", codes)
            ).forEach { add(it.osn) }
        }
        if (blocked.isNotEmpty()) {
            val preview = blocked.take(MAX_MESSAGE_OSNS).joinToString("、")
            val suffix = if (blocked.size > MAX_MESSAGE_OSNS) " 等 ${blocked.size} 款" else ""
            throw IllegalArgumentException("以下款已设置独占/保留款，不允许删除：$preview$suffix")
        }
    }

    /**
     * 上传爱库存前的校验：独占平台不是爱库存则不允许上传。
     */
    fun aikucunBlockReason(osn: String): String? {
        val code = osn.trim()
        if (code.isEmpty()) return null
        val exist = exclusiveMapper.selectOne(
            QueryWrapper<ProductExclusiveEntity>().eq("osn", code)
        ) ?: return null
        if (exist.platform == PLATFORM_AIKUCUN) return null
        return "该款已被设为「${exist.platform}」独占款，不允许上传到爱库存"
    }

    /**
     * 平台校验：超管可用任意预设平台；普通用户必须已被管理员授权该平台。
     */
    private fun resolvePlatform(platform: String, username: String, isSuperAdmin: Boolean): String {
        val name = platform.trim()
        if (name.isEmpty()) throw IllegalArgumentException("请选择平台")
        if (name !in PLATFORMS) {
            throw IllegalArgumentException("平台「$name」不是系统预设平台，只能选择：${PLATFORMS.joinToString("、")}")
        }
        if (isSuperAdmin) return name

        val granted = grantOf(username)
            ?: throw IllegalArgumentException("您还没有独占/保留平台权限，请联系管理员分配平台")
        if (granted != name) {
            throw IllegalArgumentException(
                "您的独占/保留平台权限为「$granted」，不能使用「$name」，如需调整请联系管理员"
            )
        }
        return name
    }

    private fun requireProduct(osn: String): String {
        val code = osn.trim()
        if (code.isEmpty()) throw IllegalArgumentException("款号不能为空")
        val count = productMapper.selectCount(QueryWrapper<ProductEntity>().eq("osn", code))
        if (count == 0L) throw IllegalArgumentException("商品不存在：$code")
        return code
    }

    companion object {
        const val KIND_EXCLUSIVE = "exclusive"
        const val KIND_RESERVED = "reserved"

        /** 批量操作：设置 / 移除 */
        const val ACTION_SET = "set"
        const val ACTION_REMOVE = "remove"

        const val PLATFORM_AIKUCUN = "爱库存"

        /** 系统预设平台（不可自行输入） */
        val PLATFORMS = listOf("唯品会", "天猫", "拼多多", "爱库存")

        private const val QUERY_BATCH = 500
        private const val MAX_MESSAGE_OSNS = 5
    }
}
