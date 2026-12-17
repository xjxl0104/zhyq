package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 园区员工岗位配置(oa_staff_position) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_staff_position")
public class OaStaffPosition extends BaseEntity {
    private Long departmentId;
    private String departmentName;
    private String name;
    private Integer sort;
    private String remark;
}
