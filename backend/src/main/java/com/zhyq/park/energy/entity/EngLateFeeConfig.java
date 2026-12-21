package com.zhyq.park.energy.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eng_late_fee_config")
public class EngLateFeeConfig extends BaseEntity {

    public static final String BASIS_ARREARS = "ARREARS";
    public static final String BASIS_TOTAL_DUE = "TOTAL_DUE";

    /** 日滞纳金率，默认 0.000500 (万分之五 / 0.05%/天) */
    private BigDecimal dailyRate;
    /** 催款函触发天数（超期第1天） */
    private Integer reminderDay;
    /** 滞纳金通知函触发天数（延误第7天） */
    private Integer penaltyNoticeDay;
    /** 免计宽限天数（0=超期第1天起即动态计息） */
    private Integer startAfterDays;
    /** 计息基数：ARREARS(未缴欠费本金) | TOTAL_DUE(原应收总额) */
    private String calcBasis;
    private String remark;
}
