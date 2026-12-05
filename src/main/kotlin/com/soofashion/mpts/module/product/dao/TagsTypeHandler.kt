package com.soofashion.mpts.module.product.dao

import org.apache.ibatis.type.BaseTypeHandler
import org.apache.ibatis.type.JdbcType
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.sql.CallableStatement
import java.sql.PreparedStatement
import java.sql.ResultSet

/**
 * 商品标签 TypeHandler：List<String> 与 varchar 互转。
 *
 * 写入时序列化为 JSON 数组（如 ["新品","热卖"]）；
 * 读取时优先按 JSON 数组解析，失败时兼容逗号分隔的存量格式。
 */
class TagsTypeHandler : BaseTypeHandler<List<String>>() {

    override fun setNonNullParameter(ps: PreparedStatement, i: Int, parameter: List<String>, jdbcType: JdbcType?) {
        ps.setString(i, MAPPER.writeValueAsString(parameter))
    }

    override fun getNullableResult(rs: ResultSet, columnName: String): List<String>? =
        parse(rs.getString(columnName))

    override fun getNullableResult(rs: ResultSet, columnIndex: Int): List<String>? =
        parse(rs.getString(columnIndex))

    override fun getNullableResult(cs: CallableStatement, columnIndex: Int): List<String>? =
        parse(cs.getString(columnIndex))

    private fun parse(value: String?): List<String>? {
        if (value.isNullOrBlank()) return emptyList()
        return try {
            MAPPER.readValue(value, STRING_LIST_TYPE)
        } catch (e: Exception) {
            // 兼容存量逗号分隔数据（如 "新品,热卖"）
            value.split(",").map { it.trim() }
        }
    }

    companion object {
        private val MAPPER = ObjectMapper()
        private val STRING_LIST_TYPE = object : TypeReference<List<String>>() {}
    }
}
