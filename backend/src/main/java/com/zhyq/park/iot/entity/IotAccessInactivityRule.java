package com.zhyq.park.iot.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("iot_access_inactivity_rule")
public class IotAccessInactivityRule extends BaseEntity {

    public static final String SCOPE_ALL = "ALL";
    public static final String SCOPE_TEMP_ONLY = "TEMP_ONLY";

    private Integer enabled;
    private Integer inactiveDays;
    private String applyScope;
    private LocalDateTime lastScanTime;
    private String lastScanSummary;
}
