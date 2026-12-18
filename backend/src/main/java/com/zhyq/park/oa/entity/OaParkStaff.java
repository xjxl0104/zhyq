package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/** 园区运营员工信息(oa_park_staff) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_park_staff")
public class OaParkStaff extends BaseEntity {
    private String staffNo;
    private String name;
    private String gender;
    private String unitName;
    private String department;
    private String position;
    private String phone;
    private String emergencyContact;
    private String emergencyPhone;
    private String idCardNo;
    private Long idCardFrontFileId;
    private String idCardFrontUrl;
    private Long idCardBackFileId;
    private String idCardBackUrl;
    private Long noCrimeFileId;
    private String noCrimeUrl;
    private LocalDate entryDate;
    private String employmentType;
    private String workStatus;
    private String remark;
}
