package com.zhyq.park.iot.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("iot_access_tenant_account")
public class IotAccessTenantAccount extends BaseEntity {

    private Long tenantRefId;
    private String tenantName;
    private Long orgRefId;
    private String username;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String passwordHash;

    private String contactName;
    private String contactPhone;
    private Integer status;
    private LocalDateTime lastLoginTime;
    private String remark;
}
