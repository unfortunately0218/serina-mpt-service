package com.soofashion.mpts.module.user.controller

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.util.ContactUtil
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.storage.service.ContentHash
import com.soofashion.mpts.module.storage.service.FileStorageService
import com.soofashion.mpts.module.system.service.OperationLogService
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.entity.SysUserEntity
import com.soofashion.mpts.module.user.security.CustomUserDetails
import com.soofashion.mpts.module.user.service.SysUserService
import com.soofashion.mpts.module.user.service.VerifyCodeService
import com.soofashion.mpts.module.user.service.RoleHierarchyService
import com.soofashion.mpts.module.user.vo.SendCodeVO
import com.soofashion.mpts.module.user.vo.UserMenuOptionRow
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.time.LocalDateTime

/**
 * 当前登录用户资料
 */
@RestController
@RequestMapping("/api/profile")
class ProfileController(
    private val sysUserService: SysUserService,
    private val sysUserMapper: SysUserMapper,
    private val fileStorageService: FileStorageService,
    private val verifyCodeService: VerifyCodeService,
    private val passwordEncoder: PasswordEncoder,
    private val operationLogService: OperationLogService,
    private val roleHierarchyService: RoleHierarchyService,
    private val objectMapper: ObjectMapper
) {

    private val avatarMaxBytes = 5L * 1024 * 1024
    private val avatarExtToContentType = mapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp"
    )

    /**
     * 获取当前登录用户信息（供路由守卫与个人中心使用）
     */
    @GetMapping("/info")
    fun info(): ResponseResult<Map<String, Any?>> {
        return try {
            val userDetails = currentUserDetails()
            val userId = userDetails.getUserId()
            val user = sysUserService.getByUsername(userDetails.username)
                ?: return ResponseResult.error("用户不存在")
            val roles = sysUserService.getUserRoles(userId)
            val permissions = userDetails.permissionCodes

            val data = mapOf(
                "userId" to (user.id ?: 0),
                "userName" to user.username,
                "nickname" to user.nickname,
                "phone" to user.phone,
                "email" to user.email,
                "avatar" to fileStorageService.resolveUrl(user.avatar),
                "roles" to roles,
                "roleLevel" to roleHierarchyService.currentLevel(),
                "permissions" to permissions,
                "menuPaths" to sysUserMapper.selectMenuPathsByUserId(userId),
                "hiddenMenuPaths" to readHiddenMenuPaths(userId),
                "enabled" to user.enabled,
                "createTime" to user.createTime,
                "updateTime" to user.updateTime
            )
            ResponseResult.success(data)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "获取用户信息失败")
        }
    }

    /**
     * 更新当前用户昵称（手机/邮箱改走换绑流程，此处不再直接写）
     */
    @OperationLog(module = "个人中心", action = "更新个人资料")
    @PutMapping("/update")
    fun update(@RequestBody dto: ProfileUpdateDTO): ResponseResult<Boolean> {
        return try {
            val userId = currentUserDetails().getUserId()
            val nickname = dto.nickname?.trim().orEmpty()
            if (nickname.isEmpty()) {
                return ResponseResult.error("昵称不能为空")
            }
            val wrapper = UpdateWrapper<SysUserEntity>()
            wrapper.eq("id", userId)
                .set("nickname", nickname)
            sysUserMapper.update(null, wrapper)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新昵称失败")
        }
    }

    /**
     * 上传头像（jpg/jpeg/png/webp，≤5MB）
     */
    @OperationLog(module = "个人中心", action = "上传头像")
    @PostMapping("/avatar")
    fun uploadAvatar(@RequestParam("file") file: MultipartFile): ResponseResult<Map<String, Any?>> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择头像文件")
            if (file.size > avatarMaxBytes) return ResponseResult.error("头像大小不能超过 5MB")

            val original = file.originalFilename.orEmpty()
            val ext = original.substringAfterLast('.', "").lowercase()
            val expectedContentType = avatarExtToContentType[ext]
                ?: return ResponseResult.error("仅支持 jpg/jpeg/png/webp 格式")
            val actualType = file.contentType?.lowercase().orEmpty()
            val typeOk = when (expectedContentType) {
                "image/jpeg" -> actualType == "image/jpeg" || actualType == "image/pjpeg"
                "image/png" -> actualType == "image/png"
                "image/webp" -> actualType == "image/webp"
                else -> false
            }
            if (!typeOk) {
                return ResponseResult.error("文件内容与扩展名不匹配，仅支持 jpg/jpeg/png/webp")
            }

            val userDetails = currentUserDetails()
            val userId = userDetails.getUserId()
            // 头像同样按内容 MD5 寻址，云端存储按配置追加对象前缀
            val bytes = file.bytes
            val key = fileStorageService.contentKeyOf(bytes, "avatar.$ext")
            val stored = fileStorageService.store(key, bytes, expectedContentType)
            // 头像行本身不记录存储位置，写一条去重记录供迁移/秒传判断所属存储
            fileStorageService.upsertRecord(
                hash = ContentHash.md5(bytes),
                fileName = "avatar.$ext",
                stored = stored,
                bizType = "user-avatar",
                creator = userDetails.username
            )

            // 记录旧 key，更新后清理无引用的旧头像
            val old = sysUserMapper.selectById(userId)?.avatar
            val wrapper = UpdateWrapper<SysUserEntity>()
            wrapper.eq("id", userId).set("avatar", key)
            sysUserMapper.update(null, wrapper)

            if (!old.isNullOrBlank()) {
                runCatching { fileStorageService.deleteIfUnused(old) }
            }

            ResponseResult.success(
                mapOf("key" to key, "url" to fileStorageService.resolveUrl(key))
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "上传头像失败")
        }
    }

    /**
     * 删除头像
     */
    @OperationLog(module = "个人中心", action = "删除头像")
    @DeleteMapping("/avatar")
    fun deleteAvatar(): ResponseResult<Boolean> {
        return try {
            val userId = currentUserDetails().getUserId()
            val old = sysUserMapper.selectById(userId)?.avatar
            val wrapper = UpdateWrapper<SysUserEntity>()
            wrapper.eq("id", userId).set("avatar", null)
            sysUserMapper.update(null, wrapper)
            if (!old.isNullOrBlank()) {
                runCatching { fileStorageService.deleteIfUnused(old) }
            }
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除头像失败")
        }
    }

    /**
     * 当前账号可管理的菜单树 + 已隐藏路径。
     * 仅影响个人侧边栏显示，不改变角色权限。
     */
    @GetMapping("/menu-options")
    fun menuOptions(): ResponseResult<Map<String, Any?>> {
        return try {
            val userId = currentUserDetails().getUserId()
            ResponseResult.success(
                mapOf(
                    "items" to buildMenuTree(sysUserMapper.selectMenuOptionsByUserId(userId)),
                    "hiddenPaths" to readHiddenMenuPaths(userId)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载菜单显示设置失败")
        }
    }

    /** 保存当前账号的菜单显示/隐藏设置 */
    @OperationLog(module = "个人中心", action = "设置菜单显示")
    @PutMapping("/menu-visibility")
    fun updateMenuVisibility(@RequestBody body: MenuVisibilityDTO): ResponseResult<Boolean> {
        return try {
            val userId = currentUserDetails().getUserId()
            val allowed = sysUserMapper.selectMenuPathsByUserId(userId)
                .map { normalizeMenuPath(it) }
                .filter { it.isNotEmpty() }
                .toSet()
            val hidden = body.hiddenPaths.orEmpty()
                .map { normalizeMenuPath(it) }
                .filter { it.isNotEmpty() }
                .distinct()

            val invalid = hidden.firstOrNull { it !in allowed }
            if (invalid != null) {
                return ResponseResult.error("菜单不在当前账号权限范围内：$invalid")
            }
            if (allowed.isNotEmpty() && hidden.size >= allowed.size) {
                return ResponseResult.error("至少需要保留一个菜单")
            }

            val json = if (hidden.isEmpty()) null else objectMapper.writeValueAsString(hidden)
            sysUserMapper.updateHiddenMenuPaths(userId, json)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存菜单显示设置失败")
        }
    }

    /**
     * 当前账号安全验证方式：优先展示已绑定的手机号/邮箱（脱敏），都没有才回退到旧密码。
     */
    @GetMapping("/security-channel")
    fun securityChannel(): ResponseResult<Map<String, Any?>> {
        return try {
            val userId = currentUserDetails().getUserId()
            val bound = verifyCodeService.boundChannel(userId)
            ResponseResult.success(
                mapOf(
                    "bound" to (bound != null),
                    "channel" to bound?.channel,
                    "maskedContact" to bound?.maskedContact,
                    "passwordFallback" to (bound == null)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询安全验证方式失败")
        }
    }

    /**
     * 向当前绑定手机号/邮箱发送安全验证码（改绑联系方式、修改密码前使用）。
     */
    @OperationLog(module = "个人中心", action = "发送绑定联系方式验证码", logParams = false)
    @PostMapping("/verify-bound/send")
    fun sendBoundChannelCode(): ResponseResult<Map<String, Any?>> {
        return try {
            val userId = currentUserDetails().getUserId()
            val bound = verifyCodeService.boundChannel(userId)
                ?: return ResponseResult.error("当前账号未绑定手机号或邮箱，请使用登录密码验证")
            val vo = verifyCodeService.sendBoundChannelCode(userId)
            ResponseResult.success(
                mapOf(
                    "channel" to bound.channel,
                    "maskedContact" to bound.maskedContact,
                    "verifyId" to vo.verifyId,
                    "devCode" to vo.devCode,
                    "expireSeconds" to vo.expireSeconds,
                    "resendIntervalSeconds" to vo.resendIntervalSeconds
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "发送验证码失败")
        }
    }

    /**
     * 校验绑定手机号/邮箱的验证码，签发 10 分钟安全票据。
     */
    @OperationLog(module = "个人中心", action = "校验绑定联系方式", logParams = false)
    @PostMapping("/verify-bound/confirm")
    fun confirmBoundChannelCode(@RequestBody body: BoundVerifyConfirmDTO): ResponseResult<String> {
        return try {
            val userId = currentUserDetails().getUserId()
            val scene = body.scene?.trim().orEmpty()
            if (scene != "change-contact" && scene != "password") {
                return ResponseResult.error("不支持的验证场景")
            }
            val ticket = verifyCodeService.verifyBoundChannelCode(
                userId,
                body.verifyId.orEmpty(),
                body.code.orEmpty(),
                scene
            )
            ResponseResult.success(ticket)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "校验失败")
        }
    }

    /**
     * 换绑：发送验证码。已绑定手机号/邮箱时先完成安全验证（ticket），否则校验登录密码。
     */
    @OperationLog(module = "个人中心", action = "发送换绑验证码", logParams = false)
    @PostMapping("/change-contact/send-code")
    fun sendChangeContactCode(@RequestBody body: ChangeContactSendDTO): ResponseResult<SendCodeVO> {
        return try {
            val userDetails = currentUserDetails()
            val userId = userDetails.getUserId()
            val user = sysUserService.getByUsername(userDetails.username)
                ?: return ResponseResult.error("用户不存在")
            val contact = body.contact?.trim().orEmpty()
            if (!ContactUtil.isValidPhone(contact) && !ContactUtil.isValidEmail(contact)) {
                return ResponseResult.error("无效的手机号/邮箱")
            }
            val bound = verifyCodeService.boundChannel(userId)
            if (bound != null) {
                verifyCodeService.consumeBoundTicket(userId, body.ticket, "change-contact")
            } else if (!passwordEncoder.matches(body.password.orEmpty(), user.password)) {
                return ResponseResult.error("登录密码不正确，无法换绑")
            }
            val vo = verifyCodeService.sendChangeContactCode(contact, userId)
            ResponseResult.success(vo)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "发送换绑验证码失败")
        }
    }

    /**
     * 换绑：校验验证码并写入新手机/邮箱（写入前再做一次占用校验防并发）。
     */
    @OperationLog(module = "个人中心", action = "确认换绑联系方式", logParams = false)
    @PostMapping("/change-contact/confirm")
    fun confirmChangeContact(@RequestBody body: ChangeContactConfirmDTO): ResponseResult<Boolean> {
        return try {
            val userDetails = currentUserDetails()
            val userId = userDetails.getUserId()
            val verified = verifyCodeService.verifyCode(body.verifyId.orEmpty(), body.code.orEmpty())

            // 唯一性校验：该 contact 已被其他账号占用则拒绝
            val column = verified.contactType.value
            val occupied = sysUserMapper.selectOne(
                QueryWrapper<SysUserEntity>().eq(column, verified.contactId).ne("id", userId)
            )
            if (occupied != null) {
                return ResponseResult.error("该手机号/邮箱已被其他账号占用")
            }

            val wrapper = UpdateWrapper<SysUserEntity>()
            wrapper.eq("id", userId)
            if (verified.contactType == com.soofashion.mpts.module.user.entity.VerifyCodeEntity.ContactType.PHONE) {
                wrapper.set("phone", verified.contactId)
            } else {
                wrapper.set("email", verified.contactId)
            }
            sysUserMapper.update(null, wrapper)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "换绑失败")
        }
    }

    /**
     * 修改当前用户登录密码。
     * 已绑定手机号/邮箱时需先通过绑定联系方式验证（ticket）；未绑定时才校验旧密码。
     */
    @OperationLog(module = "个人中心", action = "修改登录密码", logParams = false)
    @PutMapping("/password")
    fun changePassword(@RequestBody body: ChangePasswordDTO): ResponseResult<Boolean> {
        return try {
            val userDetails = currentUserDetails()
            val userId = userDetails.getUserId()
            val user = sysUserService.getByUsername(userDetails.username)
                ?: return ResponseResult.error("用户不存在")
            val oldPassword = body.oldPassword.orEmpty()
            val newPassword = body.newPassword.orEmpty()

            if (newPassword.length !in 6..30) return ResponseResult.error("新密码长度需为 6-30 位")
            if (passwordEncoder.matches(newPassword, user.password)) {
                return ResponseResult.error("新密码不能与当前密码相同")
            }

            val bound = verifyCodeService.boundChannel(userId)
            if (bound != null) {
                verifyCodeService.consumeBoundTicket(userId, body.ticket, "password")
            } else {
                if (oldPassword.isBlank()) return ResponseResult.error("请输入当前登录密码")
                if (!passwordEncoder.matches(oldPassword, user.password)) {
                    return ResponseResult.error("当前登录密码不正确")
                }
            }

            val encoded = passwordEncoder.encode(newPassword)
                ?: return ResponseResult.error("密码加密失败")
            sysUserMapper.update(
                null,
                UpdateWrapper<SysUserEntity>()
                    .eq("id", userId)
                    .set("password", encoded)
                    .set("update_time", LocalDateTime.now())
            )
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "修改密码失败")
        }
    }

    /**
     * 当前用户最近登录记录（含失败尝试，供安全概览展示）
     */
    @GetMapping("/login-records")
    fun loginRecords(@RequestParam(defaultValue = "8") limit: Int): ResponseResult<List<LoginRecordVO>> {
        return try {
            val username = currentUserDetails().username
            val records = operationLogService.recentAuthEvents(username, limit).map {
                LoginRecordVO(
                    id = it.id,
                    action = it.action,
                    status = it.status,
                    ip = it.ip,
                    userAgent = it.userAgent,
                    createTime = it.createTime
                )
            }
            ResponseResult.success(records)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询登录记录失败")
        }
    }

    /** 从 SecurityContext 取当前登录用户 */
    private fun currentUserDetails(): CustomUserDetails {
        val authentication = SecurityContextHolder.getContext().authentication
            ?: throw IllegalStateException("未登录")
        return authentication.principal as CustomUserDetails
    }

    private fun readHiddenMenuPaths(userId: Long): List<String> {
        val raw = sysUserMapper.selectHiddenMenuPaths(userId)?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val stored = runCatching {
            objectMapper.readValue(raw, object : TypeReference<List<String>>() {})
        }.getOrDefault(emptyList())
        val allowed = sysUserMapper.selectMenuPathsByUserId(userId)
            .map { normalizeMenuPath(it) }
            .filter { it.isNotEmpty() }
            .toSet()
        return stored.map { normalizeMenuPath(it) }.filter { it in allowed }.distinct()
    }

    private fun normalizeMenuPath(path: String): String {
        val trimmed = path.trim()
        return when {
            trimmed.isEmpty() -> ""
            trimmed.startsWith("/") -> trimmed.trimEnd('/').ifEmpty { "/" }
            else -> "/${trimmed.trimEnd('/')}"
        }
    }

    private fun buildMenuTree(rows: List<UserMenuOptionRow>): List<UserMenuOptionNode> {
        val validRows = rows.filter { !it.path.isNullOrBlank() }
        val ids = validRows.map { it.id }.toSet()
        val byParent = validRows.groupBy { it.parentId }

        fun buildNode(row: UserMenuOptionRow): UserMenuOptionNode {
            val children = byParent[row.id].orEmpty().map { buildNode(it) }
            return UserMenuOptionNode(
                id = row.id,
                name = row.name,
                path = normalizeMenuPath(row.path.orEmpty()),
                children = children
            )
        }

        return validRows
            .filter { it.parentId == 0L || it.parentId !in ids }
            .map { buildNode(it) }
    }
}

/**
 * 资料更新入参（仅昵称生效，手机/邮箱改走换绑流程）
 */
data class ProfileUpdateDTO(
    val nickname: String? = null,
    val phone: String? = null,
    val email: String? = null
)

/**
 * 换绑发送验证码入参
 */
data class ChangeContactSendDTO(
    val contact: String? = null,
    val password: String? = null,
    /** 已绑定手机号/邮箱的安全验证票据；绑定存在时必填，未绑定时使用 password */
    val ticket: String? = null
)

/**
 * 绑定联系方式验证码校验入参
 */
data class BoundVerifyConfirmDTO(
    val verifyId: String? = null,
    val code: String? = null,
    /** change-contact / password */
    val scene: String? = null
)

/**
 * 换绑确认入参
 */
data class ChangeContactConfirmDTO(
    val verifyId: String? = null,
    val code: String? = null
)

/**
 * 修改密码入参
 */
data class ChangePasswordDTO(
    val oldPassword: String? = null,
    val newPassword: String? = null,
    /** 已绑定手机号/邮箱的安全验证票据；绑定存在时必填 */
    val ticket: String? = null
)

/**
 * 个人中心最近登录记录
 */
data class LoginRecordVO(
    val id: Long?,
    val action: String,
    val status: Int,
    val ip: String?,
    val userAgent: String?,
    val createTime: LocalDateTime?
)

/** 个人菜单显示设置：隐藏路径列表 */
data class MenuVisibilityDTO(
    val hiddenPaths: List<String>? = null
)

/** 个人菜单树节点 */
data class UserMenuOptionNode(
    val id: Long,
    val name: String,
    val path: String,
    val children: List<UserMenuOptionNode> = emptyList()
)
