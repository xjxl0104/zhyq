package com.zhyq.park.vas.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 园区增值项目目录（可自由扩展） */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("vas_project")
public class VasProject extends BaseEntity {

    public static final String CAT_VENUE = "VENUE";
    public static final String CAT_TRAFFIC = "TRAFFIC";
    public static final String CAT_ENERGY_SPREAD = "ENERGY_SPREAD";
    public static final String CAT_COMMISSION = "COMMISSION";
    public static final String CAT_OTHER = "OTHER";

    public static final String SRC_EXTERNAL_MANUAL = "EXTERNAL_MANUAL";
    public static final String SRC_INTERNAL_SOLAR = "INTERNAL_SOLAR";
    public static final String SRC_EXTERNAL_API = "EXTERNAL_API";

    public static final String ST_ACTIVE = "ACTIVE";
    public static final String ST_VACANT = "VACANT";
    public static final String ST_DISABLED = "DISABLED";

    private String code;
    private String name;
    private String category;
    private String dataSource;
    private String opStatus;
    private String partnerName;
    /** 对应合同信息 */
    private String contractNo;
    private LocalDate contractStart;
    private LocalDate contractEnd;
    private BigDecimal contractAmount;
    private String billingTerms;
    private String contactName;
    private String contactPhone;
    private String metricLabel;
    private String metricUnit;
    private BigDecimal annualTarget;
    private Integer sortOrder;
    private String remark;
}
