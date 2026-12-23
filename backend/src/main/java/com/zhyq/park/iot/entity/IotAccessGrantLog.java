package com.zhyq.park.iot.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("iot_access_grant_log")
public class IotAccessGrantLog extends BaseEntity {

    private String personId;
    private String personName;
    private String action;
    private String operatorName;
    private String summary;
    private String hikStatus;
    private String hikMessage;
    private String configTaskId;
    private String downloadTaskId;
}
