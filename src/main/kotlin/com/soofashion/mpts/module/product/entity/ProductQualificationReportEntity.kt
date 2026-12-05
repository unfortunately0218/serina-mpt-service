package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import com.fasterxml.jackson.databind.ObjectMapper
import org.apache.ibatis.type.BaseTypeHandler
import org.apache.ibatis.type.JdbcType
import java.io.Serializable
import java.sql.CallableStatement
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.LocalDateTime

/**
 * 质检报告：一份文件对应一行。
 *
 * 颜色、部位在数据对象中为数组（空数组表示全部），仍落在原有 color/part 文本列：
 * 非空数组存 JSON 数组文本（值内允许逗号），空数组存空串，兼容历史单值数据。
 */
@TableName(value = "product_qualification_report", autoResultMap = true)
data class ProductQualificationReportEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var osn: String = "",

    /** 适用颜色，空数组 = 全部颜色；列 color */
    @TableField(value = "color", typeHandler = StringListTypeHandler::class)
    var colors: List<String> = emptyList(),

    /** 适用部位，空数组 = 全部部位；列 part */
    @TableField(value = "part", typeHandler = StringListTypeHandler::class)
    var parts: List<String> = emptyList(),

    /** 部位材质，如 100%绵羊毛 */
    var material: String = "",

    /** 质检报告编号，如 IST24286621 */
    @TableField("report_no")
    var reportNo: String = "",

    @TableField("storage_key")
    var storageKey: String = "",

    @TableField("file_name")
    var fileName: String = "",

    @TableField("file_size")
    var fileSize: Long = 0,

    @TableField("content_type")
    var contentType: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    var creator: String? = null
) : Serializable

/**
 * 字符串数组 <-> 文本列：非空数组存 JSON 数组文本，空数组写空串；
 * 读取时兼容历史单值文本。
 */
class StringListTypeHandler : BaseTypeHandler<List<String>>() {

    override fun setNonNullParameter(
        ps: PreparedStatement,
        i: Int,
        parameter: List<String>,
        jdbcType: JdbcType?
    ) {
        ps.setString(i, if (parameter.isEmpty()) "" else MAPPER.writeValueAsString(parameter))
    }

    override fun getNullableResult(rs: ResultSet, columnName: String): List<String> =
        parse(rs.getString(columnName))

    override fun getNullableResult(rs: ResultSet, columnIndex: Int): List<String> =
        parse(rs.getString(columnIndex))

    override fun getNullableResult(cs: CallableStatement, columnIndex: Int): List<String> =
        parse(cs.getString(columnIndex))

    private fun parse(raw: String?): List<String> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        if (text.startsWith("[")) {
            return runCatching { MAPPER.readValue(text, Array<String>::class.java).toList() }
                .getOrElse { listOf(text) }
        }
        // 历史单值数据
        return listOf(text)
    }

    companion object {
        private val MAPPER = ObjectMapper()
    }
}
