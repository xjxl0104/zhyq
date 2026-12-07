package com.zhyq.park.energy.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 缴费汇总 - 租户超额缴费预收结余池(eng_payment_credit) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eng_payment_credit")
public class EngPaymentCredit extends BaseEntity {

    public static final int STATUS_AVAILABLE = 1;
    public static final int STATUS_EXHAUSTED = 2;
    public static final int STATUS_VOID = 3;

    /** lease | utility */
    private String mode;
    /** RENT | PROPERTY | UTILITY */
    private String feeCategory;
    /** 租户/公司名称 */
    private String tenantName;
    /** 产生结余的来源账期 YYYY-MM */
    private String sourcePeriod;
    /** 来源通知单ID */
    private Long sourceNoticeId;
    /** 来源通知单编号 */
    private String sourceNoticeNo;
    /** 原始缴费回执 sys_file.id */
    private Long sourceFileId;
    /** 原始回执文件名快照 */
    private String sourceFileName;
    /** 该笔原始转账总金额 */
    private BigDecimal originalReceiptAmount;
    /** 初始入池超额结余金额 */
    private BigDecimal creditAmount;
    /** 当前剩余可用结余金额 */
    private BigDecimal remainingAmount;
    /** 1可用结余 2已全部抵扣 3已作废 */
    private Integer status;
    /** 说明与核销轨迹 */
    private String remark;
}
