package com.ambtransfer.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class TransferOrder {
    public TransferOrder() {}

    // Response filtering must not mutate an entity held in MyBatis's transaction cache.
    public TransferOrder(TransferOrder source) {
        id=source.id; orderNo=source.orderNo; userName=source.userName; userPhone=source.userPhone;
        originAddress=source.originAddress; destAddress=source.destAddress; serviceLevel=source.serviceLevel;
        originLat=source.originLat; originLng=source.originLng; destLat=source.destLat; destLng=source.destLng; dispatchMode=source.dispatchMode;
        dispatchWaitReason=source.dispatchWaitReason;
        patientNote=source.patientNote; status=source.status; assignedCompanyId=source.assignedCompanyId;
        assignedCompanyName=source.assignedCompanyName; assignedVehicleId=source.assignedVehicleId;
        assignedDriverId=source.assignedDriverId; assignedNurseId=source.assignedNurseId;
        assignedPlateNo=source.assignedPlateNo; assignedDriverName=source.assignedDriverName; assignedNurseName=source.assignedNurseName;
        finalAmount=source.finalAmount;
        actualAmount=source.actualAmount; feeRemark=source.feeRemark;
        fareBase=source.fareBase; includedKm=source.includedKm; perKm=source.perKm;
        estimateKm=source.estimateKm; reportedKm=source.reportedKm; billedKm=source.billedKm;
        mayChargeEmptyRun=source.mayChargeEmptyRun; cancelReason=source.cancelReason;
        quoteDeadline=source.quoteDeadline; quoteExpired=source.quoteExpired;
        createdAt=source.createdAt; updatedAt=source.updatedAt;
        myQuoteId=source.myQuoteId; myAmount=source.myAmount; myQuoteStatus=source.myQuoteStatus;
    }
    public Long id;
    public String orderNo;
    public String userName;
    public String userPhone;
    public String originAddress;
    public Double originLat;
    public Double originLng;
    public Double destLat;
    public Double destLng;
    public String dispatchMode;
    public String dispatchWaitReason;
    public String destAddress;
    public String serviceLevel;
    public String patientNote;
    public String status;
    public Long assignedCompanyId;
    public String assignedCompanyName;
    public Long assignedVehicleId;
    public Long assignedDriverId;
    public Long assignedNurseId;
    public String assignedPlateNo;
    public String assignedDriverName;
    public String assignedNurseName;
    public BigDecimal finalAmount;
    public BigDecimal fareBase;
    public BigDecimal includedKm;
    public BigDecimal perKm;
    public BigDecimal estimateKm;
    public BigDecimal reportedKm;
    public BigDecimal billedKm;

    public BigDecimal fareFor(BigDecimal km) {
        if (km == null || fareBase == null) return null;
        return fareBase.add(km.subtract(includedKm).max(BigDecimal.ZERO).multiply(perKm))
            .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    public BigDecimal getEstimatedAmount() { return fareFor(estimateKm); }
    public BigDecimal getMeteredAmount() { return fareFor(billedKm == null ? reportedKm : billedKm); }
    /** 费用结算：实收金额，null 表示尚未结算 */
    public BigDecimal actualAmount;
    /** 费用结算：费用备注，说明实收与报价差额的原因 */
    public String feeRemark;
    /** 费用结算：是否收取空驶费 */
    public Boolean mayChargeEmptyRun;
    /** 取消原因，仅在 status = CANCELLED 时有值 */
    public String cancelReason;
    /**
     * 报价截止时间（计算字段，不入库）。
     *
     * <p>由 {@code created_at + app.quote.ttl-hours} 实时推导，避免为截止时间单独建列：
     * 建列后一旦调整 TTL，存量订单的截止时间会与配置脱节。
     */
    public LocalDateTime quoteDeadline;
    /** 是否已超过报价截止时间（计算字段，仅在待报价/报价中阶段有意义） */
    public Boolean quoteExpired;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;
    public Long myQuoteId;
    public BigDecimal myAmount;
    public String myQuoteStatus;
}
