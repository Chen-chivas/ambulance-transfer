package com.ambtransfer.dao.db.system;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.*;

/**
 * 车行维度的经营统计。
 *
 * <p>与 {@link OverviewMapper}（平台/管理员视角）分开，因为这里的每条查询都
 * 强制按 {@code company_id} 过滤，口径是"本车行"，不返回任何跨车行数据。
 */
@Mapper
public interface CompanyStatsMapper {

    /** 中标与履约情况（订单维度）。 */
    @Select("""
        SELECT
          COUNT_BIG(*) AS wonOrders,
          COUNT_BIG(CASE WHEN status = 'COMPLETED' THEN 1 END) AS completedOrders,
          COUNT_BIG(CASE WHEN status = 'CANCELLED' THEN 1 END) AS cancelledOrders,
          COUNT_BIG(CASE WHEN status = 'TERMINATED' THEN 1 END) AS terminatedOrders,
          COUNT_BIG(CASE WHEN status NOT IN ('COMPLETED', 'CANCELLED', 'TERMINATED') THEN 1 END) AS activeOrders,
          COUNT_BIG(CASE WHEN actual_amount IS NOT NULL THEN 1 END) AS settledOrders,
          ISNULL(SUM(CASE WHEN status = 'COMPLETED' THEN final_amount END), 0) AS quotedRevenue,
          ISNULL(SUM(actual_amount), 0) AS actualRevenue
        FROM dbo.transfer_order
        WHERE assigned_company_id = #{companyId}
        """)
    Map<String, Object> orderSummary(long companyId);

    /** 报价与中标率（报价维度：同一订单可能报过价但未中标）。 */
    @Select("""
        SELECT
          COUNT_BIG(*) AS bidCount,
          COUNT_BIG(CASE WHEN status = 'WON' THEN 1 END) AS wonQuotes,
          COUNT_BIG(CASE WHEN status = 'LOST' THEN 1 END) AS lostQuotes,
          COUNT_BIG(CASE WHEN status = 'PENDING' THEN 1 END) AS pendingQuotes
        FROM dbo.quote
        WHERE company_id = #{companyId}
        """)
    Map<String, Object> quoteSummary(long companyId);

    /** 近 7 日履约量（按送达更新日统计，无数据的日期补 0）。 */
    @Select("""
        WITH days AS (
          SELECT CAST(DATEADD(DAY, -v.n, CAST(#{today} AS DATE)) AS DATE) AS day
          FROM (VALUES (0),(1),(2),(3),(4),(5),(6)) AS v(n)
        )
        SELECT days.day AS day,
               COUNT_BIG(o.id) AS orders,
               ISNULL(SUM(CASE WHEN o.status = 'COMPLETED' THEN o.actual_amount END), 0) AS revenue
        FROM days
        LEFT JOIN dbo.transfer_order o
          ON o.assigned_company_id = #{companyId}
         AND CAST(o.created_at AS DATE) = days.day
        GROUP BY days.day
        ORDER BY days.day
        """)
    List<Map<String, Object>> dailyTrend(@Param("companyId") long companyId, @Param("today") LocalDate today);
}
