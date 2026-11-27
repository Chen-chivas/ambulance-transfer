package com.ambtransfer.entity;

import java.time.LocalDateTime;

/** 订单评价：转运完成后由下单人对中标车行评分。 */
public class OrderRating {
    public Long id;
    public Long orderId;
    /** 1-5 星，数据库有 CHECK 约束兜底 */
    public Integer score;
    public String comment;
    public LocalDateTime createdAt;
}
