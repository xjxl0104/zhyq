package com.zhyq.park.energy.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 表计用量关联规则：用于共用表按比例分摊（SPLIT）或总表扣减子表（DEDUCT）。
 *
 * <ul>
 *   <li>SPLIT：来源表保留 (1 - ratio)，目标表加上 来源表原始用量 × ratio</li>
 *   <li>DEDUCT：目标表减去 来源表原始用量 × ratio（来源表自身用量不变）</li>
 * </ul>
 * 所有关联计算均基于各表当期原始读数差值，不修改 eng_reading 原值，互不干扰。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eng_meter_link")
public class MeterLink extends BaseEntity {

    public static final String TYPE_SPLIT = "SPLIT";
    public static final String TYPE_DEDUCT = "DEDUCT";

    /** 来源表计 ID */
    private Long sourceMeterId;
    /** 目标表计 ID */
    private Long targetMeterId;
    /** SPLIT / DEDUCT */
    private String linkType;
    /** 比例（0~1，如 0.5000=50%，1.0000=100%） */
    private BigDecimal ratio;
    /** 生效起始账期 yyyy-MM；为空表示所有未冻结草稿账期生效 */
    private String effectiveFrom;
    /** 说明 */
    private String remark;
    /** 1=启用 0=停用 */
    private Integer status;
}
