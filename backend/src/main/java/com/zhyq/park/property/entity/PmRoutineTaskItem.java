package com.zhyq.park.property.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 巡检任务检查项现场拍照打卡记录(pm_routine_task_item) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pm_routine_task_item")
public class PmRoutineTaskItem extends BaseEntity {
    private Long taskId;
    private Long templateItemId;
    /** 关联苗木档案ID（绿化养护专用） */
    private Long plantId;
    /** 关联苗木名称快照 */
    private String plantName;
    /** 养护类型：浇水/修剪/施肥/病虫害防治/除草保洁/综合养护 */
    private String careType;
    private Integer seqNo;
    private String itemName;
    private String areaPoint;
    private String standard;
    private Integer requirePhoto;
    private Integer minPhotos;
    private Integer checked;
    /** NORMAL | ABNORMAL */
    private String result;
    private String issueCategory;
    private String issueDesc;
    private String photoFileIds;
    private String photoUrlsJson;
    private String capturedBy;
    private LocalDateTime capturedTime;
    private Long workOrderId;
    private String workOrderCode;

    /** 关联工单当前状态（非持久化，实时回填） */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private Integer workOrderStatus;

    /** 关联工单当前状态中文（非持久化，实时回填） */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private String workOrderStatusLabel;

    /** 同位置前期班次已上报且工单尚未处理完成的遗留异常列表（非持久化，实时回填） */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private java.util.List<java.util.Map<String, Object>> carryoverIssues;
}
