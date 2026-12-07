package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_document_config")
public class OaDocumentConfig extends BaseEntity {
    private String redHeaderOrg;
    private String signOrg;
    private String prefixTenantOut;
    private String prefixInternal;
    private String prefixTenantIn;
    private String prefixGovIn;
}
