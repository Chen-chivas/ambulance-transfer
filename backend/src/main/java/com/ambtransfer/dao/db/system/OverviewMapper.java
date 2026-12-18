package com.ambtransfer.dao.db.system;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.*;

@Mapper
public interface OverviewMapper {
    @Select("""
        SELECT (SELECT COUNT_BIG(*) FROM dbo.car_company) AS companies,
          (SELECT COUNT_BIG(*) FROM dbo.car_company WHERE audit_status = 'PENDING') AS pending,
          (SELECT COUNT_BIG(*) FROM dbo.car_company WHERE audit_status = 'APPROVED' AND license_expire_at >= #{today}) AS approved,
          (SELECT COUNT_BIG(*) FROM dbo.vehicle) AS vehicles,
          (SELECT COUNT_BIG(*) FROM dbo.vehicle WHERE status = 'IDLE') AS idleVehicles
        """)
    Map<String, Long> overview(LocalDate today);

    /**
     * 订单状态分布。
     *
     * <p>新增于阶段 5 统计增强：此前概览只统计车行与车辆，看不出订单在哪个环节堆积。
     */
    @Select("""
        SELECT status, COUNT_BIG(*) AS total
        FROM dbo.transfer_order
        GROUP BY status
        ORDER BY COUNT_BIG(*) DESC
        """)
    List<Map<String, Object>> orderStatusDistribution();

    /**
     * 订单与收入汇总。
     *
     * <p>{@code quotedRevenue} 为已确认报价金额合计，{@code actualRevenue} 为已结算实收合计。
     * 两者之差即"报价与实收的差额"，也是费用备注需要解释的部分。
     */
    @Select("""
        SELECT
          COUNT_BIG(*) AS totalOrders,
          COUNT_BIG(CASE WHEN status = 'COMPLETED' THEN 1 END) AS completedOrders,
          COUNT_BIG(CASE WHEN status = 'CANCELLED' THEN 1 END) AS cancelledOrders,
          COUNT_BIG(CASE WHEN status = 'TERMINATED' THEN 1 END) AS terminatedOrders,
          COUNT_BIG(CASE WHEN status NOT IN ('COMPLETED', 'CANCELLED', 'TERMINATED') THEN 1 END) AS activeOrders,
          COUNT_BIG(CASE WHEN actual_amount IS NOT NULL THEN 1 END) AS settledOrders,
          ISNULL(SUM(CASE WHEN status = 'COMPLETED' THEN final_amount END), 0) AS quotedRevenue,
          ISNULL(SUM(actual_amount), 0) AS actualRevenue
        FROM dbo.transfer_order
        """)
    Map<String, Object> orderSummary();

    /**
     * 近 7 日下单趋势（含无订单的日期，值为 0，便于前端画折线）。
     */
    @Select("""
        WITH days AS (
          SELECT CAST(DATEADD(DAY, -v.n, CAST(#{today} AS DATE)) AS DATE) AS day
          FROM (VALUES (0),(1),(2),(3),(4),(5),(6)) AS v(n)
        )
        SELECT days.day AS day,
               COUNT_BIG(o.id) AS orders,
               ISNULL(SUM(CASE WHEN o.status = 'COMPLETED' THEN 1 ELSE 0 END), 0) AS completed,
               ISNULL(SUM(CASE WHEN o.status = 'CANCELLED' THEN 1 ELSE 0 END), 0) AS cancelled
        FROM days
        LEFT JOIN dbo.transfer_order o ON CAST(o.created_at AS DATE) = days.day
        GROUP BY days.day
        ORDER BY days.day
        """)
    List<Map<String, Object>> dailyTrend(LocalDate today);

    /**
     * 车行中标排行（按中标订单数 Top 5），附带报价金额与实收金额合计。
     *
     * <p>该查询走的是 {@code assigned_company_id}，即真正中标的车行，
     * 而不是提交过报价的车行，口径与"中标率"一致。
     */
    @Select("""
        SELECT TOP (5)
          c.id AS companyId,
          c.name AS companyName,
          COUNT_BIG(o.id) AS wonOrders,
          ISNULL(SUM(CASE WHEN o.status = 'COMPLETED' THEN o.final_amount END), 0) AS quotedRevenue,
          ISNULL(SUM(o.actual_amount), 0) AS actualRevenue,
          ISNULL(AVG(CAST(r.score AS DECIMAL(4,2))), 0) AS avgScore,
          COUNT_BIG(r.id) AS ratingCount
        FROM dbo.transfer_order o
        JOIN dbo.car_company c ON c.id = o.assigned_company_id
        LEFT JOIN dbo.order_rating r ON r.order_id = o.id
        WHERE o.status <> 'CANCELLED'
        GROUP BY c.id, c.name
        ORDER BY COUNT_BIG(o.id) DESC, c.id
        """)
    List<Map<String, Object>> companyRanking();
}
