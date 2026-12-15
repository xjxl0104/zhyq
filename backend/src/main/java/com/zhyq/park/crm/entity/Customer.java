package com.zhyq.park.crm.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("crm_customer")
public class Customer extends BaseEntity {
    /** 客户/公司名 */
    private String name;
    private String brandName;
    private String contact;
    private String phone;
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String creditCode;
    private String industry;
    /** 需求面积段 */
    private String demandArea;
    /** 客户自填/伙伴代填的结构化仓配需求，由业务入口统一校验。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String fulfillmentRequirements;
    /** 填报人提交的备注，与运营内部 remark 隔离，历史内部备注不得回传伙伴/云仓。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String intakeRemark;
    /** 意向等级 A/B/C */
    private String intentLevel;
    /** 来源线索 */
    private Long sourceLeadId;
    private String owner;
    /** 状态:1跟进中 2已签约 3已流失 */
    private Integer status;
    private String remark;
    /** 以下为 V57 全民营销加列 */
    /** 客户评级 A/B/C/D */
    private String grade;
    /** 推荐伙伴 crm_promoter.id */
    private Long referrerId;
    /** 需求类型:1仓储 2代发 3仓配 4园区入驻 */
    private Integer serviceType;
    /** 归因业务线:1租赁 2云仓 */
    private Integer bizLine;
    /** 签约方式:1园区签 2云仓直签,空=园区默认 */
    private Integer signMode;
    /** 归因判定记录 */
    private String attributionNote;
    private Long projectId;
    /** 伙伴填报的意向，不等于正式分派。仅业务端点写入，通用客户 CRUD 不可绕过分派流程。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long intendedWarehouseId;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long assignedWarehouseId;
    /** 0未分派 1待商家确认 2已承接 3已拒绝 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Integer warehouseAssignmentStatus;
    /** 本仓分配的业务员；只能经云仓主账号分配入口变更。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long warehouseSalespersonId;
    /** 0待业务员承接 1承接 2价格谈判 3签约 4货品入仓 5正式发货。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Integer warehouseSalesStage;
    /** 经明确发布、可向伙伴展示的进度，不复用内部备注。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String publicProgress;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private LocalDateTime progressUpdatedAt;
    /** 服务对接进度百分比，仅由进度业务入口更新。 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Integer progressPercentage;
    /** 分派返点政策: BULK_5000 / STANDARD / STRATEGIC */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String rebatePolicyType;
    /** 分派确认的返点单价(元/单)，商家确认承接后锁定为总计佣单价 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private java.math.BigDecimal rebateUnitPrice;
    /** 云仓商家确认承接并确认返点的时间 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private LocalDateTime rebateConfirmedAt;
}
