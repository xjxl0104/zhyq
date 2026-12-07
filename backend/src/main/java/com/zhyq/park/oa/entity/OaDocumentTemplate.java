package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_document_template")
public class OaDocumentTemplate extends BaseEntity {
    /** TENANT_OUT / INTERNAL */
    private String category;
    private String name;
    private String titleTemplate;
    private String defaultRecipient;
    private String contentTemplate;
    private Integer sort;
}
