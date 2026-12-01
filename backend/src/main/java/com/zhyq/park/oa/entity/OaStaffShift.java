package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/** 园区员工排班记录(oa_staff_shift) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_staff_shift")
public class OaStaffShift extends BaseEntity {
    private Long staffId;
    private LocalDate shiftDate;
    private String shiftCode;
    private String shiftName;
    private String startTime;
    private String endTime;
    private String postArea;
    private String remark;
}
