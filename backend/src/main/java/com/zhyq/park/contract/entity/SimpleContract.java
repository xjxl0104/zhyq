package com.zhyq.park.contract.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 简易合同台账(主要用于公司注册地址挂靠,按楼层 + 自编号房号 X01/X02 管理)。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ct_simple_contract")
public class SimpleContract extends BaseEntity {

    private Long projectId;
    /** 关联使用的合同模板ID */
    private Long templateId;
    /** 楼层号: 1, 2, 3... */
    private Integer floorNo;
    /** 自编号房号: 如 101, 102, 201, 202 */
    private String roomCode;
    private String contractNo;
    /** 承租人(乙方 / 注册公司或个人姓名) */
    private String companyName;
    /** 乙方主体类型: PERSONAL 个人 / COMPANY 公司 */
    private String lesseeType;
    /** 出租人(甲方) */
    private String lessorName;
    /** 甲方法定代表人 */
    private String lessorLegalRep;
    /** 甲方联系电话 */
    private String lessorPhone;
    private String creditCode;
    private String contactName;
    private String contactPhone;
    /** 乙方身份证号 */
    private String idCardNo;
    /** 房屋坐落 / 注册地址 */
    private String regAddress;
    /** 房地产权证号码 */
    private String propertyCertNo;
    /** 租赁用途 */
    private String usagePurpose;
    /** 建筑/使用面积(平方米) */
    private BigDecimal rentArea;
    private LocalDate startDate;
    private LocalDate endDate;
    /** 月租金额(小写,元) */
    private BigDecimal monthlyRent;
    /** 月租金额(人民币大写) */
    private String monthlyRentUpper;
    /** 保证金(元) */
    private BigDecimal deposit;
    /** 签订日期 */
    private LocalDate signDate;
    /** 合同一式份数 */
    private Integer copies;
    private BigDecimal annualFee;
    /** 1生效中 2已到期 3已注销 */
    private Integer status;
    private String remark;
    /** 自动填充生成的合同正文快照 */
    private String renderedContent;

    @TableField(exist = false)
    private Integer attachmentCount;
}
