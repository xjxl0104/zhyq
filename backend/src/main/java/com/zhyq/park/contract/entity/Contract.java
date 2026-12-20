package com.zhyq.park.contract.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 合同(biz_contract)
 * 合同类型:1正式 2意向 3草稿 4电子 5优惠 6成本 7合作
 * 合同状态:1草稿 2待审核 3待签署 4待执行 5执行中 6变更中 7退租中 8已到期 9已终止 10已归档
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("biz_contract")
public class Contract extends BaseEntity {

    /** 合同编号(全局唯一) */
    private String code;
    /** 租客 */
    private Long tenantRefId;
    private Long projectId;
    /** 关联使用的合同模板ID */
    private Long templateId;
    /** 出租人(甲方) */
    private String lessorName;
    /** 租赁区域/范围(手工填写优先;为空时列表按关联房源/应收登记表/租金合同台账自动汇总展示) */
    private String leaseScope;
    /** 房地产权证号码 */
    private String propertyCertNo;
    /** 租赁用途 */
    private String usagePurpose;
    /** 合同类型 */
    private Integer contractType;
    /** 正式合同分类: LEASE=租赁合同 / PROPERTY=物业合同 */
    private String contractCategory;
    /** 合同状态 */
    private Integer status;
    private LocalDate startDate;
    private LocalDate endDate;
    private LocalDate signDate;
    /** 租赁单价(元/㎡/月) */
    private BigDecimal rentPrice;
    /** 物业单价 */
    private BigDecimal propertyPrice;
    /** 租赁面积 */
    private BigDecimal rentArea;
    /** 保证金 */
    private BigDecimal deposit;
    /** 计费方式:1按面积单价 2固定金额 3阶梯单价 */
    private Integer chargeMode;
    /** 付款周期(月):1/3/6/12 */
    private Integer payCycle;
    /** 免租月数 */
    private Integer freeMonths;
    /** 年递增率% */
    private BigDecimal increaseRate;
    private String source;
    /** 签约时客户评级快照,租赁一次性佣金用(V57) */
    private String grade;
    /** 退租时间 */
    private LocalDate terminateDate;
    private String remark;
    /** 自动填充生成的合同正文快照 */
    private String renderedContent;
    /** 列表展示字段:租客名。正式合同列表共用,免得页面上只有一个裸 tenant_ref_id */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private String tenantName;
    /** 列表展示字段:已上传合同附件数 */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private Integer attachmentCount;
}
