package com.zhyq.park.energy.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 缴费汇总 - 钉钉开票自动通知配置(eng_dingtalk_invoice_config) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eng_dingtalk_invoice_config")
public class EngDingtalkInvoiceConfig extends BaseEntity {
    /** 1启用 0停用 */
    private Integer enabled;
    /** 钉钉群自定义机器人 Webhook URL */
    private String webhookUrl;
    /** 钉钉机器人加签密钥(选填，SEC开头) */
    private String secret;
    /** 需要 @ 提醒的开票同事手机号(逗号分隔) */
    private String atMobiles;
    /** 是否 @ 所有人(1是 0否) */
    private Integer atAll;
    /** 钉钉通知标题前缀 */
    private String titlePrefix;
    /** 补充说明 */
    private String remark;
}
