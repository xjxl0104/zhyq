package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 员工月度绩效评估模板(oa_staff_perf_template) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_staff_perf_template")
public class OaStaffPerfTemplate extends BaseEntity {
    private String name;
    private String departmentScope;
    private String positionScope;
    private Integer evalDay;
    private Integer totalScore;
    private String itemsJson;
    private Integer isDefault;
    private Integer status;
    private String remark;
}
