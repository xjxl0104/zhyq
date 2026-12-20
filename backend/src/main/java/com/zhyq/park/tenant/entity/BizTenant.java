package com.zhyq.park.tenant.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("biz_tenant")
public class BizTenant extends BaseEntity {
    private String code;
    private String name;
    /** 入驻时间（如 2026.5 / 2026-05-01） */
    private String moveInDate;
    private Integer tenantType;
    private String inviteCode;
    private String contact;
    private String phone;
    /** 多联系人JSON: [{"name":"张三","phone":"138...","role":"负责人"}] */
    private String contactsJson;
    private Long projectId;
    /** 关联房源ID数组JSON: [101,102] */
    private String roomIdsJson;
    /** 关联房源房号展示汇总: 101、102 */
    private String roomNames;
    private String industry;
    private String tags;
    private String creditCode;
    /** 营业执照附件文件ID */
    private Long licenseFileId;
    private String legalPerson;
    private String regAddress;
    private LocalDate establishDate;
    private LocalDate bizEndDate;
    private Integer status;
    private String remark;

    /** 关联的正式合同摘要列表（查询时动态聚合，不落库） */
    @TableField(exist = false)
    private List<Map<String, Object>> contracts;

    /** 新增/编辑租客时选定关联的正式合同ID列表（租赁+物业均可多选；为null时不改动既有合同关联） */
    @TableField(exist = false)
    private List<Long> linkedContractIds;
}
