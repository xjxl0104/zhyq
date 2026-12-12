package com.zhyq.park.marketing.action;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** V3.1 零底薪 S1~S6 过程动作计件 5 张表实体（对应 Flyway V181）。 */
public final class ActionPieceworkEntities {

    private ActionPieceworkEntities() {}

    @Data
    @TableName("crm_action_piece_rule")
    public static class ActionPieceRule {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String stageCode;
        private String stageName;
        private BigDecimal smallPrice;
        private BigDecimal midPrice;
        private BigDecimal largePrice;
        @TableField("require_lbs_500m")
        private Integer requireLbs500m;
        private Integer requireMAudit;
        private Integer requireP0Scan;
        private Integer enabled;
        private LocalDateTime updatedAt;
    }

    @Data
    @TableName("crm_action_record")
    public static class ActionRecord {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String bizMonth;
        private Long promoterId;
        private Long managerId;
        private Long customerId;
        private String customerName;
        private String brandShopName;
        private String creditCode;
        private String contactPhone;
        private String stageCode;
        private String evidenceJson;
        private Integer gpsDistanceM;
        private String showingCode;
        private Integer p0Confirmed;
        private BigDecimal basePaidAmount;
        private String trueupTier;
        private BigDecimal trueupDiffAmount;
        private String auditStatus;
        private String mAuditNote;
        private LocalDateTime mAuditedAt;
        private LocalDateTime submittedAt;
    }

    @Data
    @TableName("crm_action_dedup_90d")
    public static class ActionDedup90d {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String dedupKeyType;
        private String dedupKeyValue;
        private String stageCode;
        private Long firstPromoterId;
        private Long actionRecordId;
        private LocalDateTime lockUntil;
        private LocalDateTime createdAt;
    }

    @Data
    @TableName("crm_action_spot_check")
    public static class ActionSpotCheck {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String bizMonth;
        private Long actionRecordId;
        private Long promoterId;
        private Long managerId;
        private String checkStatus;
        private String checkerName;
        private String checkNote;
        private LocalDateTime checkedAt;
        private LocalDateTime createdAt;
    }

    @Data
    @TableName("crm_action_monthly_ledger")
    public static class ActionMonthlyLedger {
        @TableId(type = IdType.AUTO)
        private Long id;
        private Long tenantId;
        private String bizMonth;
        private Long promoterId;
        private String staffTrack;
        private BigDecimal selfActionAmount;
        private BigDecimal s6TrueupAmount;
        private BigDecimal mgrAllowanceRate;
        private BigDecimal mgrAllowanceAmount;
        private BigDecimal fraudPenaltyAmount;
        private BigDecimal minWageFloor;
        private BigDecimal floorTopupAmount;
        private BigDecimal finalPayableAmount;
        private Integer conversionFrozen;
        private Integer fraudVetoed;
        private String ledgerStatus;
        private LocalDateTime lockedAt;
        private LocalDateTime updatedAt;
    }
}
