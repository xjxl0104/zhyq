package com.zhyq.park.iot.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("iot_access_enroll_request")
public class IotAccessEnrollRequest extends BaseEntity {

    public static final String TYPE_ENROLL = "ENROLL";
    public static final String TYPE_RESTORE = "RESTORE";
    public static final String TYPE_FREEZE = "FREEZE";

    public static final String ST_PENDING = "PENDING";
    public static final String ST_APPROVED = "APPROVED";
    public static final String ST_REJECTED = "REJECTED";

    private Long tenantAccountId;
    private Long tenantRefId;
    private String tenantName;
    private Long orgRefId;
    private String orgName;
    private String requestType;
    private String personId;
    private String personName;
    private String phoneNo;
    private String gender;
    private String jobNo;
    private String certificateNo;
    private String cardNo;
    private String workerType;
    private String faceDataBase64;
    private String remark;
    private String status;
    private String reviewRemark;
    private String reviewedBy;
    private LocalDateTime reviewedAt;
    private String syncStatus;
    private String syncMessage;
}
