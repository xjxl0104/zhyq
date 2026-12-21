package com.zhyq.park.energy.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eng_late_fee_record")
public class EngLateFeeRecord extends BaseEntity {

    private String noticeMode;
    private Long noticeId;
    private String feeCategory;
    private String period;
    private String tenantName;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDate dueDateOverride;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal dailyRateOverride;

    private Integer waived;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal waivedAmount;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String waivedBy;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime waivedTime;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String waivedReason;

    private Integer reminderSent;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime reminderSentTime;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long reminderDocId;

    private Integer penaltyNoticeSent;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime penaltyNoticeSentTime;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long penaltyNoticeDocId;

    private String remark;
}
