package com.zhyq.park.iot.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("iot_access_grant")
public class IotAccessGrant extends BaseEntity {

    public static final String ST_ACTIVE = "ACTIVE";
    public static final String ST_FROZEN = "FROZEN";
    public static final String ST_AUTO_EXPIRED = "AUTO_EXPIRED";
    public static final String ST_REVOKED = "REVOKED";

    public static final String WORKER_REGULAR = "REGULAR";
    public static final String WORKER_TEMP = "TEMP";

    public static final String SYNC_SYNCED = "SYNCED";
    public static final String SYNC_CONFIGURED = "CONFIGURED";
    public static final String SYNC_PENDING_HIK_PERM = "PENDING_HIK_PERM";
    public static final String SYNC_FAILED = "FAILED";

    private String personId;
    private String personName;
    private String phoneNo;
    private String orgIndexCode;
    private String orgName;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long orgRefId;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantRefId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String tenantName;

    private String workerType;
    private Integer inactivityExempt;

    private String doorCodesJson;
    private String doorNames;
    private String floorCodesJson;
    private String floorNames;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime startTime;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime endTime;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime lastPassTime;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime autoExpiredAt;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String autoExpireReason;

    private String status;
    private String lastSyncStatus;
    private String lastSyncMessage;
    private String lastConfigTaskId;
    private String lastDownloadTaskId;
    private LocalDateTime lastSyncTime;
    private String remark;
}
