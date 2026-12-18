package com.zhyq.park.property.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 绿化四季养护手册配置(pm_greening_manual)：持久化可在线编辑的四季养护日历、原则、问答与安全规范。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pm_greening_manual")
public class PmGreeningManual extends BaseEntity {
    public static final String KEY_DEFAULT = "DEFAULT";
    private String manualKey;
    private String contentJson;
}
