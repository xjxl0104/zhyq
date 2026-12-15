package com.zhyq.park.marketing.v3.persistence;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * V138 ~ V141 全部 16 张全国云仓 V3.0 扩展与台账表 MyBatis-Plus 实体定义合集。
 * 注意：此 16 张表均为物理扩展/不可变审计流水表，不含逻辑删除列 deleted。
 */
public final class V3Entities {

    private V3Entities() {}

    @Data
    @TableName("crm_warehouse_dispatch_ext")
    public static class WarehouseDispatchExt {
        @TableId(value = "warehouse_id", type = IdType.INPUT)
        private Long warehouseId;
        private Long tenantId;
        private Long projectId;
        private String regionCode;
        private String categoryTags;
        private BigDecimal depositBalance;
        private BigDecimal serviceScore;
        private String tierGrade;
        private BigDecimal dispatchWeight;
        private Integer freezeNewLeads;
        @TableField("erp_passed_4gates")
        private Integer erpPassed4gates;
        private LocalDateTime updatedAt;
    }

    @Data
    @TableName("crm_warehouse_monthly_score")
    public static class WarehouseMonthlyScore {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long warehouseId;
        private Long tenantId;
        private String evalMonth;
        @TableField("timely_24h_rate")
        private BigDecimal timely24hRate;
        private BigDecimal timelyScore;
        @TableField("claim_per_10k")
        private BigDecimal claimPer10k;
        private BigDecimal claimScore;
        private BigDecimal erpOnlineRate;
        @TableField("outage_over_6h_cnt")
        private Integer outageOver6hCnt;
        private BigDecimal erpScore;
        @TableField("p0_reply_2h_rate")
        private BigDecimal p0Reply2hRate;
        private Integer validComplaintCnt;
        private BigDecimal p0Score;
        private BigDecimal totalScore;
        private String tierGrade;
        private String rawEvidenceJson;
        private LocalDateTime evaluatedAt;
        private String evalStage;
    }

    /** 云仓月度服务分评定依据（V185）：库内无自动采集点的三维指标由运营按月录入并附凭证。 */
    @Data
    @TableName("crm_warehouse_score_input")
    public static class WarehouseScoreInput {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long projectId;
        private Long warehouseId;
        private String evalMonth;
        @TableField("timely_24h_rate")
        private BigDecimal timely24hRate;
        private BigDecimal erpOnlineRate;
        @TableField("outage_over_6h_cnt")
        private Integer outageOver6hCnt;
        @TableField("p0_reply_2h_rate")
        private BigDecimal p0Reply2hRate;
        private Integer validComplaintCnt;
        private String evidenceUrl;
        private String note;
        private String enteredBy;
        private LocalDateTime enteredAt;
    }

    @Data
    @TableName("crm_wh_inquiry_showing")
    public static class WhInquiryShowing {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String inquiryNo;
        private Long customerId;
        private String creditCode;
        private Long warehouseId;
        private Long promoterId;
        private Long internalOwnerId;
        private String maskedPayload;
        private BigDecimal quotedPrice;
        private LocalDateTime p0RepliedAt;
        private String showingCode;
        private Long p0ScanUserId;
        private LocalDateTime p0ScannedAt;
        private Integer p0RealConfirmed;
        private LocalDateTime protectUntil;
        private Integer unmaskedAfterSign;
        private String poachStatus;
        private BigDecimal forfeitedDeposit;
        private BigDecimal promoterCompAmount;
        private BigDecimal platformRiskAmount;
        private LocalDateTime createdAt;
    }

    @Data
    @TableName("crm_contract_v3_ext")
    public static class ContractV3Ext {
        @TableId(value = "contract_id", type = IdType.INPUT)
        private Long contractId;
        private Long tenantId;
        private String settleChannel;
        private BigDecimal customerDeposit;
        private BigDecimal stdOrderFactor;
        private String leadSourceType;
        private String chainTopology;
        private Long internalOwnerId;
        private Long mentorP4Id;
        private Integer planChangeCountYear;
        private LocalDateTime cooldownUntil;
        private LocalDateTime updatedAt;
    }

    @Data
    @TableName("crm_contract_sub_warehouse")
    public static class ContractSubWarehouse {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long contractId;
        private Long warehouseId;
        private Long p0PromoterId;
        private BigDecimal stdPriceSnapshot;
        private BigDecimal dealPrice;
        private BigDecimal fixedDelta;
        private BigDecimal whCostFloor;
        private Integer lowPriceApproved;
        private String subStatus;
        private String switchMode;
        private Long switchedFromWh;
        private LocalDateTime effectiveAt;
        /** 自拓自接：1 表示该仓为合同开发商自有仓，日结时外部池置 0。 */
        private Integer isSelfWarehouse;
        private String selfWarehouseReason;
        private String selfWarehouseBy;
        private LocalDateTime selfWarehouseAt;
    }

    /** 外部收款主体登记（V187）：企业还是个人由财务凭主体证明登记，系统不自动判定。 */
    @Data
    @TableName("crm_mkt_payee_entity")
    public static class PayeeEntity {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long promoterId;
        private String entityType;
        private String entityName;
        private String taxNo;
        private String idNoEnc;
        private String idNoMasked;
        private String proofFile;
        private String registeredBy;
        private LocalDateTime registeredAt;
    }

    /** 外部企业 6% 增值税专用发票收验登记（V187）。 */
    @Data
    @TableName("crm_mkt_external_invoice")
    public static class ExternalInvoice {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long promoterId;
        private String settleMonth;
        private String invoiceCode;
        private String invoiceNo;
        private String sellerTaxNo;
        private BigDecimal amount;
        private Integer vatRatePct;
        private String itemName;
        private LocalDate invoiceDate;
        private String invoiceFile;
        private String status;
        private String voidReason;
        private String registeredBy;
        private LocalDateTime registeredAt;
        private String voidedBy;
        private LocalDateTime voidedAt;
    }

    /** 外部双轨集中发放登记与余额结转（V187）。 */
    @Data
    @TableName("crm_mkt_external_payout")
    public static class ExternalPayout {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long promoterId;
        private String settleMonth;
        private String entityType;
        private Integer sourceCount;
        private BigDecimal grossAmount;
        private BigDecimal reversalAmount;
        private BigDecimal withholdingTax;
        private BigDecimal netTransfer;
        private BigDecimal carryOver;
        private String bankTransferMemo;
        private String status;
        private String sourceIdsJson;
        private String preparedBy;
        private LocalDateTime preparedAt;
        private String transferVoucher;
        private String transferFile;
        private String paidBy;
        private LocalDateTime paidAt;
    }

    /** 云仓物流专票收验登记（V188）。 */
    @Data
    @TableName("crm_mkt_warehouse_invoice")
    public static class WarehouseInvoice {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long warehouseId;
        private String settleMonth;
        private String invoiceCode;
        private String invoiceNo;
        private String sellerTaxNo;
        private BigDecimal amount;
        private Integer vatRatePct;
        private LocalDate invoiceDate;
        private String invoiceFile;
        private String status;
        private String voidReason;
        private String registeredBy;
        private LocalDateTime registeredAt;
        private String voidedBy;
        private LocalDateTime voidedAt;
    }

    /** 云仓差额履约款付款登记与背靠背理赔扣除（V188）。 */
    @Data
    @TableName("crm_mkt_warehouse_payment")
    public static class WarehousePayment {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long warehouseId;
        private String settleMonth;
        private String sellerTaxNo;
        private Integer sourceCount;
        private BigDecimal grossAmount;
        private BigDecimal reversalAmount;
        private BigDecimal claimDeductAmount;
        private BigDecimal payableAmount;
        private BigDecimal carryOver;
        private String status;
        private String sourceIdsJson;
        private String claimIdsJson;
        private String preparedBy;
        private LocalDateTime preparedAt;
        private String transferVoucher;
        private String transferFile;
        private String paidBy;
        private LocalDateTime paidAt;
    }

    @Data
    @TableName("crm_warehouse_claim")
    public static class WarehouseClaim {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String claimNo;
        private Long sourceClaimOrderId;
        private Long contractId;
        private Long warehouseId;
        private String claimType;
        private BigDecimal claimAmount;
        private String deductSource;
        private String claimStatus;
        private LocalDateTime createdAt;
    }

    @Data
    @TableName("crm_settlement_dispute")
    public static class SettlementDispute {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String settleMonth;
        private Long warehouseId;
        private Long contractId;
        private Integer disputedOrders;
        private BigDecimal disputedAmount;
        private String disputeReason;
        private String disputeStatus;
        private LocalDateTime createdAt;
    }

    @Data
    @TableName("crm_commission_v3_ledger")
    public static class CommissionV3Ledger {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private LocalDate bizDate;
        private String settleMonth;
        private Long contractId;
        private Long warehouseId;
        private String payeeRole;
        private Long payeeId;
        private String poolType;
        private BigDecimal amount;
        private String holdStatus;
        private Long reversalOfId;
        private String calcTraceJson;
        private LocalDateTime createdAt;
    }

    @Data
    @TableName("crm_promoter_track_ext")
    public static class PromoterTrackExt {
        @TableId(value = "promoter_id", type = IdType.INPUT)
        private Long promoterId;
        private Long tenantId;
        private String staffTrack;
        private String directGrade;
        private Long internalOwnerId;
        private Long mentorP4Id;
        private Long sysUserId;
        private String zhirenEmpNo;
        private String zhirenDeptId;
        private String employmentStatus;
        private LocalDateTime updatedAt;
    }

    @Data
    @TableName("crm_direct_grade_rule")
    public static class DirectGradeRule {
        @TableId(value = "grade_code", type = IdType.INPUT)
        private String gradeCode;
        private String roleType;
        private Integer tierLevel;
        private BigDecimal basePay;
        private BigDecimal kpiBasePay;
        private BigDecimal totalFixedPay;
        private Integer minQDailyOrders;
        private Integer pureDirectExemptOrders;
        private Integer minActiveSubCnt;
        private Integer minSeniorSubCnt;
    }

    @Data
    @TableName("crm_visit_checkin")
    public static class VisitCheckin {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long promoterId;
        private String customerName;
        private String lbsAddress;
        private Integer lbsDistanceM;
        private String photoWatermarkUrl;
        private String visitSummary;
        private Long coManagerId;
        private Integer coConfirmed;
        private String mgrComment;
        private LocalDateTime mgrCommentAt;
        private LocalDateTime checkinAt;
    }

    @Data
    @TableName("crm_direct_monthly_kpi")
    public static class DirectMonthlyKpi {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String evalMonth;
        private Long promoterId;
        private String gradeCode;
        private BigDecimal metric1Score;
        private BigDecimal metric2Score;
        private BigDecimal metric3Score;
        private Integer flyOrderVeto;
        private BigDecimal totalScore;
        private String kpiGrade;
        private BigDecimal kpiCoeff;
        private LocalDateTime lockedAt;
        private String zhirenSyncStatus;
        private String rawEvidenceJson;
    }

    @Data
    @TableName("crm_direct_payroll_bill")
    public static class DirectPayrollBill {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String payMonth;
        private Long promoterId;
        private String zhirenEmpNo;
        private String gradeCode;
        private BigDecimal basePay;
        private BigDecimal processKpiPay;
        private BigDecimal pool1PaidPay;
        private BigDecimal pool2PaidPay;
        private BigDecimal unpaidHoldAmount;
        private BigDecimal totalPayable;
        private String hrProvider;
        private String zhirenSyncStatus;
        private String zhirenTraceId;
        private LocalDateTime createdAt;
    }

    @Data
    @TableName("crm_contract_commission_plan")
    public static class ContractCommissionPlan {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long contractId;
        private Long ownerP4Id;
        private String chainTopology;
        private String memberWeightsJson;
        private String memberBindingsJson;
        private String planStatus;
        private String effectiveMonth;
        private Integer isInitialPlan;
        private Integer changeYear;
        private String downwardReason;
        private String createdBy;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
    }

    @Data
    @TableName("crm_direct_kpi_appeal_review")
    public static class DirectKpiAppealReview {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String evalMonth;
        private Long promoterId;
        private String recordType;
        private String evidenceUrls;
        private String appealOrReviewNote;
        private BigDecimal adjustedScoreDelta;
        private String reviewStatus;
        private Long reviewerId;
        private LocalDateTime submittedAt;
        private LocalDateTime reviewedAt;
    }

    @Data
    @TableName("crm_internal_device_mutex_guard")
    public static class InternalDeviceMutexGuard {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private Long sysUserId;
        private String phoneHash;
        private String idCardHash;
        private String deviceFingerprint;
        private LocalDateTime resignedCooldownUntil;
        private Integer activeGuard;
        private LocalDateTime updatedAt;
    }

    @Data
    @TableName("crm_zhiren_outbox")
    public static class ZhirenOutbox {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String messageId;
        private String billType;
        private String endpoint;
        private String payloadJson;
        private String hmacSignature;
        private Integer retryCount;
        private String syncStatus;
        private String lastError;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
    }
}
