package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 员工月度绩效评估记录(oa_staff_performance) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_staff_performance")
public class OaStaffPerformance extends BaseEntity {
    private Long staffId;
    private String perfMonth;
    private Long templateId;
    private String templateName;
    private String scoresJson;
    private BigDecimal totalScore;
    private String grade;
    private String evalStatus;
    private String evaluatorName;
    private LocalDate evalDate;
    private String summaryComment;
    private String improvementPlan;
}
