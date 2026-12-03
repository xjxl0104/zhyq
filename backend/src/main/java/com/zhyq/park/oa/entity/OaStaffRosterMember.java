package com.zhyq.park.oa.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 月度排班人员增减记录(oa_staff_roster_member) */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("oa_staff_roster_member")
public class OaStaffRosterMember extends BaseEntity {
    public static final String MODE_INCLUDED = "INCLUDED";
    public static final String MODE_EXCLUDED = "EXCLUDED";

    private String rosterMonth;
    private Long staffId;
    private String memberMode;
    private Integer sortOrder;
}
