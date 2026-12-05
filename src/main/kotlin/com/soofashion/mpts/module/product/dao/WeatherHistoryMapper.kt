package com.soofashion.mpts.module.product.dao

import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 历史天气日缓存。
 *
 * 天气是历史事实，按城市 + 日期唯一落库；再次查询同一区间时直接读库，不再调用 UAPI。
 */
@Mapper
interface WeatherHistoryMapper {

    @Select(
        """
        SELECT city, stat_date, weather, weather_code, temp_max, temp_min, rain, rained, has_data
        FROM weather_history_daily
        WHERE city = #{city}
          AND stat_date BETWEEN #{startDate} AND #{endDate}
        ORDER BY stat_date
        """
    )
    fun selectRange(
        @Param("city") city: String,
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<Map<String, Any?>>

    @Insert(
        """
        <script>
        INSERT INTO weather_history_daily
          (city, stat_date, weather, weather_code, temp_max, temp_min, rain, rained, has_data, source)
        VALUES
        <foreach collection="rows" item="row" separator=",">
          (#{row.city}, #{row.statDate}, #{row.weather}, #{row.weatherCode}, #{row.tempMax},
           #{row.tempMin}, #{row.rain}, #{row.rained}, #{row.hasData}, #{row.source})
        </foreach>
        ON DUPLICATE KEY UPDATE
          weather = VALUES(weather),
          weather_code = VALUES(weather_code),
          temp_max = VALUES(temp_max),
          temp_min = VALUES(temp_min),
          rain = VALUES(rain),
          rained = VALUES(rained),
          has_data = VALUES(has_data),
          source = VALUES(source)
        </script>
        """
    )
    fun upsertBatch(@Param("rows") rows: List<WeatherHistoryRow>)
}

data class WeatherHistoryRow(
    val city: String,
    val statDate: LocalDate,
    val weather: String?,
    val weatherCode: Int?,
    val tempMax: BigDecimal?,
    val tempMin: BigDecimal?,
    val rain: BigDecimal,
    val rained: Boolean,
    val hasData: Boolean,
    val source: String
)
