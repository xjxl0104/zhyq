package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 园区员工部门配置(oa_staff_department) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_staff_department")
public class OaStaffDepartment extends BaseEntity {
    private String name;
    private Integer sort;
    private String remark;
}
