package com.zhyq.park.iot.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("iot_access_org")
public class IotAccessOrg extends BaseEntity {

    private String orgName;
    private String hikOrgIndexCode;
    private String parentHikOrgCode;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantRefId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String tenantName;

    private String doorCodesJson;
    private String doorNames;
    private String floorCodesJson;
    private String floorNames;

    private Integer defaultValidDays;
    private Integer followContractEnd;
    private String defaultWorkerType;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer inactivityDaysOverride;

    private Integer status;
    private String remark;
}
