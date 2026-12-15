package com.zhyq.park.vas.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 园区增值月度收支与经营指标汇总 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("vas_monthly_record")
public class VasMonthlyRecord extends BaseEntity {

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_AUTO_SOLAR = "AUTO_SOLAR";
    public static final String SOURCE_API = "API";

    private Long projectId;
    /** 所属月份 yyyy-MM */
    private String period;
    /** 本月创收/收入(元) */
    private BigDecimal revenue;
    /** 本月成本/支出(元) */
    private BigDecimal cost;
    /** 本月净收益(元)=收入-成本 */
    private BigDecimal netProfit;
    /** 核心业务指标数值（如车次/度数/吨位） */
    private BigDecimal metricValue;
    /** 来源：MANUAL / AUTO_SOLAR / API */
    private String sourceType;
    private String remark;
}
