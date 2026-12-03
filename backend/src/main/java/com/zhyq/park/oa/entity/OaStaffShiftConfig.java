package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 排班班次工作时间配置(oa_staff_shift_config) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_staff_shift_config")
public class OaStaffShiftConfig extends BaseEntity {
    private String shiftCode;
    private String shiftName;
    private String shortLabel;
    private String startTime;
    private String endTime;
    private Integer sortOrder;
    private Integer enabled;
    private String remark;
}
