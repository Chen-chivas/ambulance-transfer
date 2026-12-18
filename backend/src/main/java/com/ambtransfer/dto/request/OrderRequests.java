package com.ambtransfer.dto.request;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public final class OrderRequests {
    private OrderRequests() {}

    public record Create(@NotBlank @Size(max = 50) String userName,
                         @NotBlank @Pattern(regexp = "[0-9+() -]{5,30}") String userPhone,
                         @NotBlank @Size(max = 255) String originAddress,
                         @NotBlank @Size(max = 255) String destAddress,
                         @NotNull @Pattern(regexp = "BASIC|MONITORING") String serviceLevel,
                         @Size(max = 1000) String patientNote) {}

    public record Bid(@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                      @Size(max = 500) String remark) {}

    public record Select(@Positive long quoteId,
                         @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount) {}

    /**
     * 取消订单。原因必填，写入 transfer_order.cancel_reason 并记入订单时间轴。
     */
    public record Cancel(@NotBlank(message = "取消原因不能为空")
                         @Size(max = 500, message = "取消原因不能超过 500 字") String reason) {}

    /**
     * 费用结算。仅对已送达（COMPLETED）且尚未结算的订单执行一次。
     *
     * @param actualAmount 实收金额，可为 0（如公益转运），但不得为负
     * @param emptyRunFee  是否收取空驶费
     * @param feeRemark    费用备注，说明与报价差额的原因
     */
    public record Settle(@NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal actualAmount,
                         @NotNull Boolean emptyRunFee,
                         @Size(max = 500, message = "费用备注不能超过 500 字") String feeRemark,
                         @DecimalMin("0.01") @DecimalMax("99999") @Digits(integer=5, fraction=2) BigDecimal billedKm) {}

    /**
     * 订单评价：转运完成后由下单人对中标车行评分。
     *
     * @param score   1-5 星
     * @param comment 可选留言
     */
    public record Rate(@NotNull @Min(value = 1, message = "评分最低 1 星")
                       @Max(value = 5, message = "评分最高 5 星") Integer score,
                       @Size(max = 500, message = "评价内容不能超过 500 字") String comment) {}

    public record Reroute(@NotBlank @Size(max = 255) String destination,
                          @NotBlank @Size(max = 200) String reason,
                          @DecimalMin("-90") @DecimalMax("90") Double latitude,
                          @DecimalMin("-180") @DecimalMax("180") Double longitude) {}

    public record Terminate(@NotBlank @Size(max = 300) String reason,
                            @NotBlank @Size(max = 300) String handover,
                            @NotNull Boolean vehicleReady) {}
}
