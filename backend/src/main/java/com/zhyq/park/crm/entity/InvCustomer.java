package com.zhyq.park.crm.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 招商板块独立客户档案（与全民营销 crm_customer 完全隔离，严禁互通或混用）：
 * - bizType = WAREHOUSE_LEASE：租仓客户
 * - bizType = ECOMMERCE：电商/云仓发货客户
 * - channelId 关联渠道管理（crm_channel），清晰追溯渠道来源。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("crm_inv_customer")
public class InvCustomer extends BaseEntity {
    public static final String BIZ_LEASE = "WAREHOUSE_LEASE";
    public static final String BIZ_ECOMMERCE = "ECOMMERCE";

    private String customerNo;
    private String bizType;
    private String name;
    private String brandName;
    private String contact;
    private String contactPosition;
    private String phone;
    private String wechat;
    private String industry;
    private String source;

    /** 关联渠道管理 crm_channel.id */
    private Long channelId;
    private String channelName;
    private String channelCategory;

    // —— 租仓客户字段 ——
    private String demandArea;
    private String coopMode;
    private String budgetPrice;
    private String coopPeriod;
    private String intentPark;

    // —— 电商/发货客户字段 ——
    private String salesPlatforms;
    private String productCategories;
    private String productWeights;
    private String skuCount;
    private String dailyOrders;
    private String itemsPerParcel;
    private String couriers;
    private String warehouseMode;
    private String currentCouriers;
    private String painPoints;

    // —— 定位与拜访 ——
    private String region;
    private String address;
    private BigDecimal lng;
    private BigDecimal lat;
    private Integer visited;
    /** 最近跟进日期（由跟进记录自动回写） */
    private LocalDate lastFollowDate;
    /** 累计跟进次数（由跟进记录自动回写） */
    private Integer followCount;
    /** 下次跟进计划 */
    private LocalDateTime nextFollow;

    private String grade;
    private String ownerName;
    /** 1跟进中 2已签约 3已暂缓/流失 */
    private Integer status;
    private String remark;
    /** 历史从 crm_lead 迁移过来的原线索ID */
    private Long migratedLeadId;

    /** 当前关联的活跃需求线索数量（非表字段，分页查询时动态回填） */
    @TableField(exist = false)
    private Integer activeLeadCount;
}
