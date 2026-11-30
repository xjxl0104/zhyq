package com.zhyq.park.crm.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 招商地图：广州市产业园考察台账（建筑信息、运营信息、使用性质、租金情况、地理定位）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("crm_map_park")
public class MapPark extends BaseEntity {
    private String parkName;
    private String district;
    private String address;
    private BigDecimal lng;
    private BigDecimal lat;

    // 建筑信息
    private String totalArea;
    private String vacantArea;
    private String buildingStructure;
    private String floorHeight;
    private String floorLoad;
    private String fireGrade;
    private String loadingDock;

    // 运营与使用性质
    private String usageNature;
    private String operatorName;
    private String contactName;
    private String contactPhone;
    private String occupancyRate;
    private String mainTenants;

    // 租金情况
    private String rentPrice;
    private String propertyFee;
    private String minLeaseArea;
    private String rentFreePolicy;

    // 考察情况
    /** 1已考察 0待考察 */
    private Integer visitStatus;
    private LocalDate visitDate;
    private String visitorName;
    private String advantageDesc;
    private String remark;
}
