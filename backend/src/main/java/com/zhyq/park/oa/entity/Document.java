package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 园区公文(oa_document)
 * 4 大业务分类：
 * - TENANT_OUT: 对租户发文（物业 -> 租户）
 * - INTERNAL:   内部通知（物业内部）
 * - TENANT_IN:  租户致函（租户 -> 物业）
 * - GOV_IN:     行政收函（政府/消防/街道/供电等外部来函）
 * 状态：1草稿 2待处理(收函)/核稿 3已签发 4已归档
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_document")
public class Document extends BaseEntity {

    public static final String CAT_TENANT_OUT = "TENANT_OUT";
    public static final String CAT_INTERNAL = "INTERNAL";
    public static final String CAT_TENANT_IN = "TENANT_IN";
    public static final String CAT_GOV_IN = "GOV_IN";

    public static final String MODE_ONLINE = "ONLINE";
    public static final String MODE_OFFLINE = "OFFLINE";

    /** 文号（如 DP租发〔2026〕001号） */
    private String docNo;
    /** 标题 */
    private String title;
    /** 兼容旧字段：收文/发文 */
    private String docType;
    /** 4大业务分类：TENANT_OUT / INTERNAL / TENANT_IN / GOV_IN */
    private String category;
    /** 录入方式：ONLINE 在线起草 / OFFLINE 线下拖拽上传 */
    private String sourceMode;
    /** 来文单位/拟稿部门 */
    private String fromUnit;
    /** 主送对象（租户名称 / 全体租户 / 部门） */
    private String recipient;
    /** 对方原文号（收函选填） */
    private String origDocNo;
    /** 使用模板ID */
    private Long templateId;
    /** 成文/收文日期 */
    private LocalDate docDate;
    /** 处理截止日期（收函选填） */
    private LocalDate deadline;
    /** 红头及落款单位 */
    private String redHeaderOrg;
    /** 可选电子印章ID */
    private Long sealId;
    /** 复函关联的原收函ID */
    private Long replyToId;
    /** 备注 */
    private String remark;
    /** 正文 */
    private String content;
    /** 状态:1草稿 2待处理/核稿 3已签发 4已归档 */
    private Integer status;
    /** 签发人 */
    private String signBy;
    /** 签发时间 */
    private LocalDateTime signTime;

    @TableField(exist = false)
    private Integer attachmentCount;
}
