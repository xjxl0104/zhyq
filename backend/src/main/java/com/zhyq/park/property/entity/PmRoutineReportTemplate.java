package com.zhyq.park.property.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 物业巡检报告模板(pm_routine_report_template) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pm_routine_report_template")
public class PmRoutineReportTemplate extends BaseEntity {
    private String moduleType;
    private String name;
    private String reportTitle;
    private String orgName;
    private String projectName;
    private Integer includePhotos;
    private Integer includeIssues;
    private Integer includeSummary;
    private String signRoles;
    private String footerNote;
    private Integer isDefault;
    private Integer status;
}
