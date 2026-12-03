package com.zhyq.park.energy.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 缴费汇总 - 钉钉自动收票收件箱与归档记录(eng_dingtalk_invoice_inbox) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eng_dingtalk_invoice_inbox")
public class EngDingtalkInvoiceInbox extends BaseEntity {
    private String msgId;
    private String conversationId;
    private String conversationTitle;
    private String senderNick;
    private String senderStaffId;
    private String sessionWebhook;
    /** DINGTALK_STREAM | MANUAL_TEST */
    private String sourceType;
    private String originalFileName;
    private Long stagedFileId;
    private String messageHint;

    private String extractedBuyer;
    private String extractedSeller;
    private BigDecimal extractedAmount;
    private String extractedInvoiceNo;
    private String extractedPeriod;
    private String sourceMethod;

    /** AUTO_ARCHIVED | AMBIGUOUS | PENDING_REVIEW | MANUAL_BOUND | IGNORED */
    private String matchStatus;
    private String matchedMode;
    private Long matchedNoticeId;
    private String matchedNoticeNo;
    private String matchedPeriod;
    private String matchedTenantName;
    private String matchedCategory;
    private Long archivedFileId;

    private String candidatesJson;
    private String reason;
}
