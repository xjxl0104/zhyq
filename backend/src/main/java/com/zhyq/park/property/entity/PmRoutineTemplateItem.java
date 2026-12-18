package com.zhyq.park.property.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 巡检模板检查项(pm_routine_template_item) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pm_routine_template_item")
public class PmRoutineTemplateItem extends BaseEntity {
    private Long templateId;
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
}
