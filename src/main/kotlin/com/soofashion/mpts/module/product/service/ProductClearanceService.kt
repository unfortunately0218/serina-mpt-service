package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.product.dao.ProductClearancePlanApproverMapper
import com.soofashion.mpts.module.product.dao.ProductClearancePlanMapper
import com.soofashion.mpts.module.product.dao.ProductClearancePlanStyleApprovalMapper
import com.soofashion.mpts.module.product.dao.ProductClearancePlanStyleMapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dto.ClearanceApproveDTO
import com.soofashion.mpts.module.product.dto.ClearancePlanSaveDTO
import com.soofashion.mpts.module.product.entity.ProductClearancePlanApproverEntity
import com.soofashion.mpts.module.product.entity.ProductClearancePlanEntity
import com.soofashion.mpts.module.product.entity.ProductClearancePlanStyleApprovalEntity
import com.soofashion.mpts.module.product.entity.ProductClearancePlanStyleEntity
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.vo.ClearanceApproverVO
import com.soofashion.mpts.module.product.vo.ClearancePlanDetailVO
import com.soofashion.mpts.module.product.vo.ClearancePlanVO
import com.soofashion.mpts.module.product.vo.ClearanceStyleApprovalVO
import com.soofashion.mpts.module.product.vo.ClearanceStyleColorVO
import com.soofashion.mpts.module.product.vo.ClearanceStyleOptionVO
import com.soofashion.mpts.module.product.vo.ClearanceStyleVO
import com.soofashion.mpts.module.notification.service.NotificationService
import com.soofashion.mpts.module.storage.service.FileStorageService
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.entity.SysUserEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 清仓计划
 *
 * 流程：
 * 1. 创建者填写计划名称、指定审批人、批量选择款式（草稿）；
 * 2. 提交审批后，计划内全部审批人逐款审批（允许清仓 / 不允许清仓 + 备注）；
 *    任一审批人拒绝即不允许清仓，全部审批人允许才算该款审批通过；
 * 3. 计划内全部款审批完成后，创建者推进计划；
 * 4. 推进后，审批允许清仓的款在商品列表展示「清仓款+计划名称」标签。
 *
 * 限制：
 * - 独占款 / 保留款不可加入清仓计划；
 * - 一个款同时只能存在于一个未完成（审批中/待推进/已推进）的清仓计划中。
 */
@Service
class ProductClearanceService(
    private val planMapper: ProductClearancePlanMapper,
    private val styleMapper: ProductClearancePlanStyleMapper,
    private val approverMapper: ProductClearancePlanApproverMapper,
    private val approvalMapper: ProductClearancePlanStyleApprovalMapper,
    private val productMapper: ProductMapper,
    private val sysUserMapper: SysUserMapper,
    private val productLockService: ProductLockService,
    private val productImageService: ProductImageService,
    private val productSkuService: ProductSkuService,
    private val notificationService: NotificationService,
    private val fileStorageService: FileStorageService
) {

    companion object {
        const val STATUS_DRAFT = 0
        const val STATUS_APPROVING = 1
        const val STATUS_READY = 2
        const val STATUS_STARTED = 3

        const val STYLE_PENDING = 0
        const val STYLE_APPROVED = 1
        const val STYLE_REJECTED = 2

        private const val QUERY_BATCH = 500
        private const val BIZ_CLEARANCE = "CLEARANCE"
    }

    /** 款库存快照：合计 + 有库存颜色 */
    private data class StyleStock(val total: Int = 0, val colors: List<ColorStock> = emptyList())

    // ====================== 查询 ======================

    fun page(
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        status: Int?,
        username: String,
        isAdmin: Boolean
    ): Page<ClearancePlanVO> {
        val wrapper = QueryWrapper<ProductClearancePlanEntity>()
            .like(!keyword.isNullOrBlank(), "name", keyword?.trim())
            .eq(status != null, "status", status)
            .orderByDesc("id")
        val result = planMapper.selectPage(Page(pageNum, pageSize), wrapper)
        val plans = result.records
        if (plans.isEmpty()) {
            val empty = Page<ClearancePlanVO>(pageNum, pageSize, result.total)
            empty.records = emptyList()
            return empty
        }
        val ids = plans.mapNotNull { it.id }
        val stylesByPlan = styleMapper.selectList(
            QueryWrapper<ProductClearancePlanStyleEntity>().`in`("plan_id", ids)
        ).groupBy { it.planId }
        val approversByPlan = approverMapper.selectList(
            QueryWrapper<ProductClearancePlanApproverEntity>().`in`("plan_id", ids)
        ).groupBy { it.planId }
        val stockByOsn = styleStocks(stylesByPlan.values.flatten().map { it.osn })
        val voPage = Page<ClearancePlanVO>(pageNum, pageSize, result.total)
        voPage.records = plans.map { plan ->
            val styles = stylesByPlan[plan.id].orEmpty()
            toPlanVO(
                plan,
                styles,
                approversByPlan[plan.id].orEmpty(),
                styles.sumOf { stockByOsn[it.osn]?.total ?: 0 },
                username,
                isAdmin
            )
        }
        return voPage
    }

    fun detail(id: Long, username: String, isAdmin: Boolean): ClearancePlanDetailVO {
        val plan = planMapper.selectById(id) ?: throw IllegalArgumentException("清仓计划不存在")
        val styles = styleMapper.selectList(
            QueryWrapper<ProductClearancePlanStyleEntity>()
                .eq("plan_id", id)
                .orderByAsc("id")
        )
        val approvers = approverMapper.selectList(
            QueryWrapper<ProductClearancePlanApproverEntity>().eq("plan_id", id)
        )
        val approvalsByStyle = approvalMapper.selectList(
            QueryWrapper<ProductClearancePlanStyleApprovalEntity>().eq("plan_id", id)
        ).groupBy { it.styleId }
        val stockByOsn = styleStocks(styles.map { it.osn })
        val productsByOsn = if (styles.isEmpty()) emptyMap() else productMapper.selectList(
            QueryWrapper<ProductEntity>().`in`("osn", styles.map { it.osn })
        ).associateBy { it.osn }
        val covers = productImageService.listCoverByOsns(styles.map { it.osn })
        val rawUrls = covers.map { it.url }
        val urls = fileStorageService.resolveUrls(rawUrls)
        val thumbs = fileStorageService.thumbnailUrls(rawUrls, 190, 240)
        val imageMap = covers.mapIndexed { index, image ->
            image.osn to (urls.getOrNull(index) to thumbs.getOrNull(index))
        }.toMap()
        val approverOrder = approvers.sortedBy { it.id }.mapIndexed { index, item -> item.username to index }.toMap()
        return ClearancePlanDetailVO(
            plan = toPlanVO(
                plan, styles, approvers,
                styles.sumOf { stockByOsn[it.osn]?.total ?: 0 },
                username, isAdmin
            ),
            styles = styles.map { style ->
                toStyleVO(
                    style,
                    stockByOsn[style.osn] ?: StyleStock(),
                    approvalsByStyle[style.id].orEmpty(),
                    approverOrder,
                    productsByOsn[style.osn],
                    imageMap[style.osn]
                )
            }
        )
    }

    /**
     * 选款弹窗：按款分页列出商品，支持与商品列表一致的品类/品牌/供应商/季节/标签筛选，
     * 并标记独占 / 保留 / 已在其它清仓计划中的状态。
     */
    fun styleOptions(
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        osnKeywords: List<String>?,
        msnKeywords: List<String>?,
        categories: List<String>?,
        brandSns: List<String>?,
        suppliers: List<String>?,
        supplierCodes: List<String>?,
        tags: List<String>?,
        seasons: List<String>?,
        excludePlanId: Long?
    ): Page<ClearanceStyleOptionVO> {
        val wrapper = QueryWrapper<ProductEntity>()
        val text = keyword?.trim()
        if (!text.isNullOrEmpty()) {
            wrapper.and { nested ->
                nested.like("osn", text)
                    .or().like("name", text)
                    .or().like("msn", text)
            }
        }
        // 款号批量：逐项模糊匹配，命中任一即返回
        val osnValues = normalizeValues(osnKeywords)
        if (osnValues.isNotEmpty()) {
            wrapper.and { nested ->
                osnValues.forEachIndexed { index, value ->
                    if (index > 0) nested.or()
                    nested.like("osn", value)
                }
            }
        }
        // 货号批量：逐项匹配商品主货号与款内 SKU 货号
        val msnValues = normalizeValues(msnKeywords)
        if (msnValues.isNotEmpty()) {
            wrapper.and { nested ->
                msnValues.forEachIndexed { index, value ->
                    if (index > 0) nested.or()
                    nested.apply(
                        "(msn LIKE {0} OR EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn AND ps.msn LIKE {0}))",
                        "%$value%"
                    )
                }
            }
        }
        val categoryValues = normalizeValues(categories)
        val brandValues = normalizeValues(brandSns)
        val supplierValues = normalizeValues(suppliers)
        val supplierCodeValues = normalizeValues(supplierCodes)
        val tagValues = normalizeValues(tags)
        wrapper
            .`in`(categoryValues.isNotEmpty(), "category", categoryValues)
            .`in`(brandValues.isNotEmpty(), "brand_sn", brandValues)
            .`in`(supplierValues.isNotEmpty(), "supplier", supplierValues)
            .`in`(supplierCodeValues.isNotEmpty(), "supplier_code", supplierCodeValues)
        // 标签存 JSON 数组（如 ["流量-高效"]），多选时要求同时包含全部所选标签
        tagValues.forEach { tag -> wrapper.apply("tags LIKE {0}", "%\"$tag\"%") }
        // 季节按款号推导，翻译成款号集合后过滤
        val seasonOsns = resolveOsnsBySeasons(seasons)
        if (seasonOsns != null) {
            if (seasonOsns.isEmpty()) {
                wrapper.apply("1 = 0")
            } else {
                wrapper.`in`("osn", seasonOsns)
            }
        }
        wrapper.orderByDesc("id")
        val result = productMapper.selectPage(Page(pageNum, pageSize), wrapper)
        val rows = result.records
        if (rows.isEmpty()) {
            val empty = Page<ClearanceStyleOptionVO>(pageNum, pageSize, result.total)
            empty.records = emptyList()
            return empty
        }
        val osns = rows.map { it.osn }
        val lockMap = productLockService.mapByOsns(osns)
        val activePlans = activePlanNames(osns, excludePlanId)

        val covers = productImageService.listCoverByOsns(osns)
        val rawUrls = covers.map { it.url }
        val urls = fileStorageService.resolveUrls(rawUrls)
        val thumbs = fileStorageService.thumbnailUrls(rawUrls, 190, 240)
        val imageMap = covers.mapIndexed { index, image ->
            image.osn to (urls.getOrNull(index) to thumbs.getOrNull(index))
        }.toMap()

        val voPage = Page<ClearanceStyleOptionVO>(pageNum, pageSize, result.total)
        voPage.records = rows.map { product ->
            val lock = lockMap[product.osn]
            val exclusive = lock?.exclusive
            val reserved = lock?.reserved.orEmpty()
            val activePlan = activePlans[product.osn]
            val reasons = mutableListOf<String>()
            if (exclusive != null) reasons += "独占款（${exclusive.platform}）"
            if (reserved.isNotEmpty()) reasons += "保留款"
            if (activePlan != null) reasons += "已在清仓计划「$activePlan」中"
            val cover = imageMap[product.osn]
            ClearanceStyleOptionVO(
                osn = product.osn,
                styleName = product.name,
                msn = product.msn,
                category = product.category,
                imageUrl = cover?.first,
                thumbUrl = cover?.second,
                exclusivePlatform = exclusive?.platform,
                reservedPlatforms = reserved.map { it.platform },
                activePlanName = activePlan,
                selectable = reasons.isEmpty(),
                disabledReason = reasons.joinToString("；")
            )
        }
        return voPage
    }

    fun styleCategories(): List<String> = productMapper.selectDistinctCategories()

    /**
     * 商品列表标签：已推进计划中审批允许清仓的款 → 计划名称。
     */
    fun startedPlanNames(osns: Collection<String>): Map<String, String> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        val styles = codes.chunked(QUERY_BATCH).flatMap { batch ->
            styleMapper.selectList(
                QueryWrapper<ProductClearancePlanStyleEntity>()
                    .`in`("osn", batch)
                    .eq("status", STYLE_APPROVED)
            )
        }
        if (styles.isEmpty()) return emptyMap()
        val planIds = styles.map { it.planId }.distinct()
        val plans = planMapper.selectList(
            QueryWrapper<ProductClearancePlanEntity>()
                .`in`("id", planIds)
                .eq("status", STATUS_STARTED)
        ).associateBy { it.id }
        return styles
            .mapNotNull { style -> plans[style.planId]?.let { style.osn to it.name } }
            .toMap()
    }

    /**
     * 未被其它未完成计划占用的款号 → 计划名称
     */
    private fun activePlanNames(osns: List<String>, excludePlanId: Long?): Map<String, String> {
        if (osns.isEmpty()) return emptyMap()
        val styles = osns.chunked(QUERY_BATCH).flatMap { batch ->
            styleMapper.selectList(
                QueryWrapper<ProductClearancePlanStyleEntity>().`in`("osn", batch)
            )
        }.filter { it.planId != excludePlanId }
        if (styles.isEmpty()) return emptyMap()
        val plans = planMapper.selectList(
            QueryWrapper<ProductClearancePlanEntity>()
                .`in`("id", styles.map { it.planId }.distinct())
                .`in`("status", STATUS_APPROVING, STATUS_READY, STATUS_STARTED)
        ).associateBy { it.id }
        return styles
            .mapNotNull { style -> plans[style.planId]?.let { style.osn to it.name } }
            .toMap()
    }

    // ====================== 写操作 ======================

    @Transactional
    fun create(request: ClearancePlanSaveDTO, username: String, userId: Long): Long {
        val name = requireName(request.name)
        val approvers = resolveApprovers(request.approverUsernames)
        val products = resolveProducts(request.osns)
        validateNotLocked(products)
        validateNotInActivePlan(products.map { it.osn }, null)

        val now = LocalDateTime.now()
        val plan = ProductClearancePlanEntity(
            name = name,
            status = STATUS_DRAFT,
            remark = request.remark.trim(),
            creatorId = userId,
            creator = username,
            createTime = now,
            updateTime = now
        )
        planMapper.insert(plan)
        saveApprovers(plan.id!!, approvers)
        saveStyles(plan.id!!, products)
        return plan.id!!
    }

    @Transactional
    fun update(id: Long, request: ClearancePlanSaveDTO, username: String, isAdmin: Boolean) {
        val plan = requirePlan(id)
        requireDraft(plan)
        requireOwner(plan, username, isAdmin)
        val name = requireName(request.name)
        val approvers = resolveApprovers(request.approverUsernames)
        val products = resolveProducts(request.osns)
        validateNotLocked(products)
        validateNotInActivePlan(products.map { it.osn }, id)

        plan.name = name
        plan.remark = request.remark.trim()
        plan.updateTime = LocalDateTime.now()
        planMapper.updateById(plan)

        approverMapper.delete(
            QueryWrapper<ProductClearancePlanApproverEntity>().eq("plan_id", id)
        )
        saveApprovers(id, approvers)

        // 草稿阶段款式整体重存，旧款的审批记录一并清理
        approvalMapper.delete(
            QueryWrapper<ProductClearancePlanStyleApprovalEntity>().eq("plan_id", id)
        )
        styleMapper.delete(
            QueryWrapper<ProductClearancePlanStyleEntity>().eq("plan_id", id)
        )
        saveStyles(id, products)
    }

    @Transactional
    fun submit(id: Long, username: String, isAdmin: Boolean) {
        val plan = requirePlan(id)
        requireDraft(plan)
        requireOwner(plan, username, isAdmin)
        val styleCount = styleMapper.selectCount(
            QueryWrapper<ProductClearancePlanStyleEntity>().eq("plan_id", id)
        )
        if (styleCount <= 0) throw IllegalArgumentException("请先选择清仓款式")
        val approverCount = approverMapper.selectCount(
            QueryWrapper<ProductClearancePlanApproverEntity>().eq("plan_id", id)
        )
        if (approverCount <= 0) throw IllegalArgumentException("请先指定审批人")
        plan.status = STATUS_APPROVING
        plan.submitTime = LocalDateTime.now()
        plan.updateTime = plan.submitTime
        planMapper.updateById(plan)
        notifyApprovalPending(plan, styleCount)
    }

    /**
     * 撤回提交：审批中的计划回到草稿，清空款级审批记录并重置款状态，
     * 同时撤销审批人的待审批提醒，便于修改后重新提交。
     */
    @Transactional
    fun withdraw(id: Long, username: String, isAdmin: Boolean) {
        val plan = requirePlan(id)
        if (plan.status != STATUS_APPROVING) {
            throw IllegalArgumentException("只有审批中的计划可以撤回提交")
        }
        requireOwner(plan, username, isAdmin)
        approvalMapper.delete(
            QueryWrapper<ProductClearancePlanStyleApprovalEntity>().eq("plan_id", id)
        )
        styleMapper.update(
            null,
            com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<ProductClearancePlanStyleEntity>()
                .eq("plan_id", id)
                .set("status", STYLE_PENDING)
                .set("approver", null)
                .set("approve_remark", "")
                .set("approve_time", null)
        )
        plan.status = STATUS_DRAFT
        plan.updateTime = LocalDateTime.now()
        // updateById 会跳过 null 字段，撤回必须显式清空提交时间
        planMapper.update(
            null,
            com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<ProductClearancePlanEntity>()
                .eq("id", id)
                .set("status", STATUS_DRAFT)
                .set("submit_time", null)
                .set("update_time", plan.updateTime)
        )
        notificationService.removeByBiz(BIZ_CLEARANCE, id)
    }

    @Transactional
    fun start(id: Long, username: String, isAdmin: Boolean) {
        val plan = requirePlan(id)
        if (plan.status != STATUS_READY) {
            throw IllegalArgumentException("计划内款式尚未全部审批完成，不能推进")
        }
        requireOwner(plan, username, isAdmin)
        plan.status = STATUS_STARTED
        plan.startTime = LocalDateTime.now()
        plan.updateTime = plan.startTime
        planMapper.updateById(plan)
    }

    /** 任何状态的计划都允许删除；是否出现删除入口由删除权限控制 */
    @Transactional
    fun delete(id: Long, username: String, isAdmin: Boolean) {
        val plan = requirePlan(id)
        requireOwner(plan, username, isAdmin)
        approvalMapper.delete(
            QueryWrapper<ProductClearancePlanStyleApprovalEntity>().eq("plan_id", id)
        )
        styleMapper.delete(QueryWrapper<ProductClearancePlanStyleEntity>().eq("plan_id", id))
        approverMapper.delete(
            QueryWrapper<ProductClearancePlanApproverEntity>().eq("plan_id", id)
        )
        planMapper.deleteById(id)
        notificationService.removeByBiz(BIZ_CLEARANCE, id)
    }

    /**
     * 款级审批：记录当前审批人的决定，再按「任一拒绝 → 不允许清仓；全部审批人允许 → 允许清仓」重算款状态。
     * 计划内全部款不再是待审批时，计划进入待推进。
     */
    @Transactional
    fun approve(styleId: Long, request: ClearanceApproveDTO, username: String) {
        val style = styleMapper.selectById(styleId)
            ?: throw IllegalArgumentException("清仓款式不存在")
        val plan = requirePlan(style.planId)
        if (plan.status != STATUS_APPROVING) {
            throw IllegalArgumentException("计划当前不在审批中")
        }
        val approvers = approverMapper.selectList(
            QueryWrapper<ProductClearancePlanApproverEntity>().eq("plan_id", plan.id)
        )
        val self = approvers.firstOrNull { it.username == username }
            ?: throw IllegalArgumentException("只有该计划指定的审批人可以审批")
        applyApproval(plan, style, request, self, approvers)
        refreshPlanStatus(plan)
    }

    /**
     * 款级批量审批：同一审批人对多款提交相同决定与备注。
     * 全部成功或全部回滚；任一款不属于该计划时拒绝整批操作。
     */
    @Transactional
    fun approveBatch(
        planId: Long,
        styleIds: List<Long>,
        request: ClearanceApproveDTO,
        username: String
    ): Int {
        val plan = requirePlan(planId)
        if (plan.status != STATUS_APPROVING) {
            throw IllegalArgumentException("计划当前不在审批中")
        }
        val ids = styleIds.filter { it > 0 }.distinct()
        if (ids.isEmpty()) throw IllegalArgumentException("请先选择要审批的款式")
        val approvers = approverMapper.selectList(
            QueryWrapper<ProductClearancePlanApproverEntity>().eq("plan_id", planId)
        )
        val self = approvers.firstOrNull { it.username == username }
            ?: throw IllegalArgumentException("只有该计划指定的审批人可以审批")
        val styles = styleMapper.selectList(
            QueryWrapper<ProductClearancePlanStyleEntity>()
                .eq("plan_id", planId)
                .`in`("id", ids)
        )
        if (styles.size != ids.size) {
            throw IllegalArgumentException("部分款式不属于该计划，请刷新后重试")
        }
        styles.forEach { style -> applyApproval(plan, style, request, self, approvers) }
        refreshPlanStatus(plan)
        return styles.size
    }

    private fun applyApproval(
        plan: ProductClearancePlanEntity,
        style: ProductClearancePlanStyleEntity,
        request: ClearanceApproveDTO,
        self: ProductClearancePlanApproverEntity,
        approvers: List<ProductClearancePlanApproverEntity>
    ) {
        val username = self.username
        val now = LocalDateTime.now()
        val existing = approvalMapper.selectOne(
            QueryWrapper<ProductClearancePlanStyleApprovalEntity>()
                .eq("style_id", style.id)
                .eq("username", username)
        )
        if (existing == null) {
            approvalMapper.insert(
                ProductClearancePlanStyleApprovalEntity(
                    planId = plan.id!!,
                    styleId = style.id!!,
                    osn = style.osn,
                    username = username,
                    nickname = self.nickname,
                    approved = request.approved,
                    remark = request.remark.trim(),
                    approveTime = now
                )
            )
        } else {
            existing.approved = request.approved
            existing.remark = request.remark.trim()
            existing.nickname = self.nickname
            existing.approveTime = now
            approvalMapper.updateById(existing)
        }

        val approvals = approvalMapper.selectList(
            QueryWrapper<ProductClearancePlanStyleApprovalEntity>().eq("style_id", style.id)
        )
        val anyRejected = approvals.any { !it.approved }
        val allApproved = approvers.isNotEmpty() && approvers.all { approver ->
            approvals.any { it.username == approver.username && it.approved }
        }
        style.status = when {
            anyRejected -> STYLE_REJECTED
            allApproved -> STYLE_APPROVED
            else -> STYLE_PENDING
        }
        style.approver = username
        style.approveRemark = request.remark.trim()
        style.approveTime = now
        styleMapper.updateById(style)
    }

    /** 计划内全部款不再待审批时，计划进入待推进 */
    private fun refreshPlanStatus(plan: ProductClearancePlanEntity) {
        val pending = styleMapper.selectCount(
            QueryWrapper<ProductClearancePlanStyleEntity>()
                .eq("plan_id", plan.id)
                .eq("status", STYLE_PENDING)
        )
        if (pending <= 0 && plan.status == STATUS_APPROVING) {
            plan.status = STATUS_READY
            plan.updateTime = LocalDateTime.now()
            planMapper.updateById(plan)
            // 计划已审批完成，待审批提醒随之失效
            notificationService.removeByBiz(BIZ_CLEARANCE, plan.id)
        }
    }

    /** 提交审批后通知计划内全部审批人，链接直达计划详情 */
    private fun notifyApprovalPending(plan: ProductClearancePlanEntity, styleCount: Long) {
        val approvers = approverMapper.selectList(
            QueryWrapper<ProductClearancePlanApproverEntity>().eq("plan_id", plan.id)
        )
        notificationService.removeByBiz(BIZ_CLEARANCE, plan.id)
        notificationService.push(
            usernames = approvers.map { it.username },
            title = "清仓计划待审批",
            content = "${plan.creator} 提交了「${plan.name}」，共 $styleCount 款待审批",
            link = "/product/clearance/${plan.id}",
            bizType = BIZ_CLEARANCE,
            bizId = plan.id
        )
    }

    // ====================== 私有工具 ======================

    private fun requirePlan(id: Long): ProductClearancePlanEntity =
        planMapper.selectById(id) ?: throw IllegalArgumentException("清仓计划不存在")

    private fun requireDraft(plan: ProductClearancePlanEntity) {
        if (plan.status != STATUS_DRAFT) {
            throw IllegalArgumentException("只有草稿状态的计划可以编辑或提交")
        }
    }

    private fun requireOwner(plan: ProductClearancePlanEntity, username: String, isAdmin: Boolean) {
        if (!isAdmin && plan.creator != username) {
            throw IllegalArgumentException("只有计划创建者可以执行该操作")
        }
    }

    private fun requireName(name: String): String {
        val value = name.trim()
        if (value.isEmpty()) throw IllegalArgumentException("计划名称不能为空")
        if (value.length > 64) throw IllegalArgumentException("计划名称不能超过 64 个字符")
        return value
    }

    private fun normalizeValues(values: List<String>?): List<String> =
        values.orEmpty()
            .flatMap { it.split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /** 把季节条件翻译成款号集合：命中为空表示筛选后无数据，null 表示未按季节筛选 */
    private fun resolveOsnsBySeasons(seasons: List<String>?): List<String>? {
        val wanted = normalizeValues(seasons).toSet()
        if (wanted.isEmpty()) return null
        return productMapper.selectList(QueryWrapper<ProductEntity>().select("osn"))
            .map { it.osn }
            .filter { resolveSeason(it) in wanted }
            .distinct()
    }

    /** 款号 → 库存合计与有库存颜色（箱及仓位主仓+进货仓+天猫仓 + 云仓） */
    private fun styleStocks(osns: Collection<String>): Map<String, StyleStock> =
        productSkuService.colorStocksByOsns(osns)
            .mapValues { (_, colors) -> StyleStock(colors.sumOf { it.stock }, colors) }

    private fun resolveApprovers(usernames: List<String>): List<SysUserEntity> {
        val names = usernames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (names.isEmpty()) throw IllegalArgumentException("请至少指定一个审批人")
        val users = names.chunked(QUERY_BATCH).flatMap { batch ->
            sysUserMapper.selectList(
                QueryWrapper<SysUserEntity>()
                    .`in`("username", batch)
                    .eq("enabled", 1)
            )
        }
        val found = users.map { it.username }.toSet()
        val missing = names.filter { it !in found }
        if (missing.isNotEmpty()) {
            throw IllegalArgumentException("审批人不存在或已停用：${missing.joinToString("、")}")
        }
        return names.map { name -> users.first { it.username == name } }
    }

    private fun resolveProducts(osns: List<String>): List<ProductEntity> {
        val codes = osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (codes.isEmpty()) throw IllegalArgumentException("请至少选择一个清仓款式")
        val products = codes.chunked(QUERY_BATCH).flatMap { batch ->
            productMapper.selectList(QueryWrapper<ProductEntity>().`in`("osn", batch))
        }
        val found = products.map { it.osn }.toSet()
        val missing = codes.filter { it !in found }
        if (missing.isNotEmpty()) {
            throw IllegalArgumentException("以下款号不存在：${missing.joinToString("、")}")
        }
        return codes.map { code -> products.first { it.osn == code } }
    }

    private fun validateNotLocked(products: List<ProductEntity>) {
        val lockMap = productLockService.mapByOsns(products.map { it.osn })
        val locked = products.filter { product ->
            val lock = lockMap[product.osn]
            lock?.exclusive != null || !lock?.reserved.isNullOrEmpty()
        }
        if (locked.isNotEmpty()) {
            throw IllegalArgumentException(
                "独占款 / 保留款不可加入清仓计划：${locked.joinToString("、") { it.osn }}"
            )
        }
    }

    private fun validateNotInActivePlan(osns: List<String>, excludePlanId: Long?) {
        val active = activePlanNames(osns, excludePlanId)
        if (active.isNotEmpty()) {
            throw IllegalArgumentException(
                "以下款号已在其它清仓计划中：" +
                    active.entries.joinToString("、") { "${it.key}（${it.value}）" }
            )
        }
    }

    private fun saveApprovers(planId: Long, users: List<SysUserEntity>) {
        val now = LocalDateTime.now()
        users.forEach { user ->
            approverMapper.insert(
                ProductClearancePlanApproverEntity(
                    planId = planId,
                    username = user.username,
                    nickname = user.nickname ?: "",
                    createTime = now
                )
            )
        }
    }

    private fun saveStyles(planId: Long, products: List<ProductEntity>) {
        val now = LocalDateTime.now()
        products.forEach { product ->
            styleMapper.insert(
                ProductClearancePlanStyleEntity(
                    planId = planId,
                    osn = product.osn,
                    styleName = product.name,
                    msn = product.msn,
                    category = product.category,
                    marketPrice = product.marketPrice,
                    salePrice = product.salePrice,
                    status = STYLE_PENDING,
                    createTime = now
                )
            )
        }
    }

    private fun toPlanVO(
        plan: ProductClearancePlanEntity,
        styles: List<ProductClearancePlanStyleEntity>,
        approvers: List<ProductClearancePlanApproverEntity>,
        stockQty: Int,
        username: String,
        isAdmin: Boolean
    ): ClearancePlanVO {
        val approved = styles.count { it.status == STYLE_APPROVED }
        val rejected = styles.count { it.status == STYLE_REJECTED }
        val pending = styles.count { it.status == STYLE_PENDING }
        val owner = isAdmin || plan.creator == username
        val approver = approvers.any { it.username == username }
        return ClearancePlanVO(
            id = plan.id ?: 0,
            name = plan.name,
            status = plan.status,
            remark = plan.remark,
            creator = plan.creator,
            creatorId = plan.creatorId,
            approvers = approvers
                .sortedBy { it.id }
                .map { ClearanceApproverVO(it.username, it.nickname) },
            styleCount = styles.size,
            approvedCount = approved,
            rejectedCount = rejected,
            pendingCount = pending,
            stockQty = stockQty,
            canEdit = plan.status == STATUS_DRAFT && owner,
            canSubmit = plan.status == STATUS_DRAFT && owner,
            canWithdraw = plan.status == STATUS_APPROVING && owner,
            canStart = plan.status == STATUS_READY && owner,
            canDelete = owner,
            canApprove = plan.status == STATUS_APPROVING && approver,
            createTime = plan.createTime,
            submitTime = plan.submitTime,
            startTime = plan.startTime
        )
    }

    private fun toStyleVO(
        style: ProductClearancePlanStyleEntity,
        stock: StyleStock,
        approvals: List<ProductClearancePlanStyleApprovalEntity>,
        approverOrder: Map<String, Int>,
        product: ProductEntity?,
        cover: Pair<String?, String?>?
    ): ClearanceStyleVO {
        val sortedApprovals = approvals.sortedWith(
            compareBy({ approverOrder[it.username] ?: Int.MAX_VALUE }, { it.approveTime })
        )
        val latest = sortedApprovals.maxByOrNull { it.approveTime }
        return ClearanceStyleVO(
            id = style.id ?: 0,
            planId = style.planId,
            osn = style.osn,
            styleName = style.styleName,
            msn = style.msn,
            category = style.category,
            brandSn = product?.brandSn ?: "",
            brandName = product?.brandName ?: "",
            supplier = product?.supplier ?: "",
            supplierCode = product?.supplierCode ?: "",
            season = resolveSeason(style.osn),
            tags = product?.tags.orEmpty(),
            imageUrl = cover?.first,
            thumbUrl = cover?.second,
            marketPrice = style.marketPrice,
            salePrice = style.salePrice,
            status = style.status,
            stockQty = stock.total,
            colors = stock.colors.map { ClearanceStyleColorVO(it.color, it.stock) },
            approvals = sortedApprovals.map {
                ClearanceStyleApprovalVO(
                    username = it.username,
                    nickname = it.nickname,
                    approved = it.approved,
                    remark = it.remark,
                    approveTime = it.approveTime
                )
            },
            approver = latest?.username ?: style.approver,
            approveRemark = latest?.remark ?: style.approveRemark,
            approveTime = latest?.approveTime ?: style.approveTime
        )
    }
}
