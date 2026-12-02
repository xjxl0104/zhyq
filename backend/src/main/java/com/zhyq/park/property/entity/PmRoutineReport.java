package com.zhyq.park.property.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/** 物业巡检报告记录(pm_routine_report) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pm_routine_report")
public class PmRoutineReport extends BaseEntity {
    private String moduleType;
    private String reportNo;
    private LocalDate reportDate;
    private String title;
    private Long templateId;
    private String templateName;
    private String taskIds;
    private Integer taskCount;
    private Integer completedCount;
    private Integer issueCount;
    private String snapshotJson;
    private String creatorName;
    private String remark;
}
