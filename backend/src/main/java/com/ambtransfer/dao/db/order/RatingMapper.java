package com.ambtransfer.dao.db.order;

import com.ambtransfer.entity.OrderRating;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.*;

@Mapper
public interface RatingMapper {
    @Select("SELECT * FROM dbo.order_rating WHERE order_id = #{orderId}")
    OrderRating findByOrder(long orderId);

    @Insert("INSERT INTO dbo.order_rating(order_id, score, comment) VALUES(#{orderId}, #{score}, #{comment})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OrderRating rating);

    @Select("SELECT COUNT(*) FROM dbo.order_rating WHERE order_id = #{orderId}")
    int exists(long orderId);

    /**
     * 某车行的评价汇总：平均分、评价数、各星级分布。
     *
     * <p>评价表本身不存 company_id，通过 transfer_order.assigned_company_id 关联，
     * 避免冗余字段与订单归属不一致。CANCELLED 订单不会有评价（只有 COMPLETED 可评）。
     */
    @Select("""
        SELECT
          COUNT_BIG(*) AS ratingCount,
          ISNULL(AVG(CAST(r.score AS DECIMAL(4,2))), 0) AS avgScore,
          ISNULL(SUM(CASE WHEN r.score = 5 THEN 1 ELSE 0 END), 0) AS score5,
          ISNULL(SUM(CASE WHEN r.score = 4 THEN 1 ELSE 0 END), 0) AS score4,
          ISNULL(SUM(CASE WHEN r.score = 3 THEN 1 ELSE 0 END), 0) AS score3,
          ISNULL(SUM(CASE WHEN r.score = 2 THEN 1 ELSE 0 END), 0) AS score2,
          ISNULL(SUM(CASE WHEN r.score = 1 THEN 1 ELSE 0 END), 0) AS score1
        FROM dbo.order_rating r
        JOIN dbo.transfer_order o ON o.id = r.order_id
        WHERE o.assigned_company_id = #{companyId}
        """)
    Map<String, Object> companySummary(long companyId);

    /** 车行最近收到的评价（带订单号，便于对照）。 */
    @Select("""
        SELECT TOP (10)
          r.id AS id, r.score AS score, r.comment AS comment, r.created_at AS createdAt,
          o.order_no AS orderNo, o.user_name AS userName
        FROM dbo.order_rating r
        JOIN dbo.transfer_order o ON o.id = r.order_id
        WHERE o.assigned_company_id = #{companyId}
        ORDER BY r.created_at DESC, r.id DESC
        """)
    List<Map<String, Object>> companyRecentRatings(long companyId);
}
