package com.zhyq.park.property.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhyq.park.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 园区绿化苗木档案(pm_greening_plant)：一树一档/一区一档，承载苗木图鉴、习性、四季养护标准与健康状态。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pm_greening_plant")
public class PmGreeningPlant extends BaseEntity {

    public static final String HEALTH_HEALTHY = "HEALTHY";
    public static final String HEALTH_ATTENTION = "ATTENTION";
    public static final String HEALTH_PEST_ALERT = "PEST_ALERT";
    public static final String HEALTH_WEAK = "WEAK";

    private String code;
    private String name;
    private String aliasName;
    private String scientificName;
    /** 分类: 乔木类 / 灌木类 / 地被草坪类 / 花境与盆栽植物类 */
    private String category;
    /** 位置描述 */
    private String zoneName;
    /** 室外图纸所属楼层ID */
    private Long mapFloorId;
    /** 室外图纸文件ID */
    private Long mapPlanFileId;
    /** 室外图纸主定位X(0~1) */
    private BigDecimal mapX;
    /** 室外图纸主定位Y(0~1) */
    private BigDecimal mapY;
    /** 室外图纸多点位JSON [{x,y,label}] */
    private String mapPointsJson;
    /** 规格特征 */
    private String specDesc;
    /** 数量/面积 */
    private String quantityDesc;
    /** 计量单位 */
    private String unit;
    /** 光照习性 */
    private String lightHabit;
    /** 需水习性 */
    private String waterHabit;
    /** 识别特征 */
    private String identifyFeature;
    /** 生长习性 */
    private String growthHabit;
    /** 浇水养护标准 */
    private String wateringStd;
    /** 施肥养护标准 */
    private String fertilizingStd;
    /** 修剪养护标准 */
    private String pruningStd;
    /** 病虫害防治标准 */
    private String pestControlStd;
    /** 养护小贴士 */
    private String careTips;
    /** 健康状态: HEALTHY / ATTENTION / PEST_ALERT / WEAK */
    private String healthStatus;
    private Long coverPhotoFileId;
    private String photoUrlsJson;
    private LocalDateTime lastCareTime;
    private String lastCareBy;
    private Integer sortOrder;
    private Integer status;

    /** 累计养护打卡次数（查询实时聚合） */
    @TableField(exist = false)
    private Integer careCount;
}
