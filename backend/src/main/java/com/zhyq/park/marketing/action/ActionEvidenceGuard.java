package com.zhyq.park.marketing.action;

import com.zhyq.park.common.exception.BizException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 动作计件的服务端硬校验与工资托底的纯函数（开发手册第十二章 S1~S5 采集要求、第十三章第 15 条）。
 *
 * <ul>
 *   <li>S1：通话不少于 90 秒，并挂载通话录音。</li>
 *   <li>S2：十项核心云仓画像逐项填写，并上传决策人微信沟通截图与店铺主页或发货后台单量截图。</li>
 *   <li>S3：实时定位不超过 500 米，现场水印照不少于 2 张，另附名片、执照或面单照之一。</li>
 *   <li>最低工资托底：动作费、提成与津贴合计后只补一次，已补过的部分不重复补。</li>
 * </ul>
 */
public final class ActionEvidenceGuard {

    /** S2 十项核心云仓画像的字段名（手册第十二章 S2 行①至⑩）。 */
    public static final List<String> S2_PROFILE_FIELDS = List.of(
            "creditCode", "mainPlatformShop", "dailyOrderVolume", "skuCountAvgWeight", "currentWarehouseArea",
            "currentCostPerOrder", "painPoints", "specialRequirements", "expectedSwitchTime", "decisionMakerWechat");

    public static final int S1_MIN_CALL_SECONDS = 90;
    public static final int S3_MIN_WATERMARK_PHOTOS = 2;
    public static final int LBS_MAX_METERS = 500;

    private ActionEvidenceGuard() {}

    /** 按动作阶段校验证据是否齐全；不齐全时拒绝，不进入审核。 */
    public static void requireEvidence(String stage, Integer gpsDistanceM, Map<String, Object> evidence) {
        Map<String, Object> ev = evidence == null ? Map.of() : evidence;
        switch (stage) {
            case "S1" -> {
                int seconds = intValue(ev.get("callDurationSec"));
                if (seconds < S1_MIN_CALL_SECONDS) {
                    throw new BizException(400, "S1 校验未通过：通话时长须不少于 " + S1_MIN_CALL_SECONDS + " 秒（当前 "
                            + seconds + " 秒）");
                }
                if (isBlank(ev.get("callRecording"))) throw new BizException(400, "S1 校验未通过：须挂载通话录音");
            }
            case "S2" -> {
                Object profile = ev.get("profile");
                if (!(profile instanceof Map<?, ?> map)) throw new BizException(400, "S2 校验未通过：须填写十项核心云仓画像");
                for (String field : S2_PROFILE_FIELDS) {
                    if (isBlank(map.get(field))) throw new BizException(400, "S2 校验未通过：画像第 "
                            + (S2_PROFILE_FIELDS.indexOf(field) + 1) + " 项未填写");
                }
                if (isBlank(ev.get("wechatScreenshot"))) throw new BizException(400, "S2 校验未通过：须上传决策人微信沟通需求截图");
                if (isBlank(ev.get("shopScreenshot"))) throw new BizException(400, "S2 校验未通过：须上传店铺主页或发货后台单量截图");
            }
            case "S3" -> {
                ActionEvidenceService.requireDeviceLocation(ev);
                if (gpsDistanceM == null) throw new BizException(400, "S3 校验未通过：须上传实时定位，未定位不计费");
                if (gpsDistanceM < 0 || gpsDistanceM > LBS_MAX_METERS) {
                    throw new BizException(400, "S3 校验未通过：实时定位距客户地址超过 " + LBS_MAX_METERS + " 米");
                }
                if (sizeOf(ev.get("watermarkPhotos")) < S3_MIN_WATERMARK_PHOTOS) {
                    throw new BizException(400, "S3 校验未通过：现场水印照须不少于 " + S3_MIN_WATERMARK_PHOTOS + " 张");
                }
                if (isBlank(ev.get("auxEvidenceFile"))) {
                    throw new BizException(400, "S3 校验未通过：须附名片、执照或面单照之一");
                }
            }
            default -> { }
        }
    }

    /**
     * 本期还应补的最低工资托底差额：托底线减去动作费、已补托底与本期提成，小于 0 时不再补。
     * 动作费、津贴、托底与提成合计后只补一次。
     */
    public static BigDecimal topUpDue(BigDecimal floor, BigDecimal actionPayable, BigDecimal alreadyTopUp,
                                       BigDecimal commission) {
        if (floor == null || floor.signum() <= 0) return new BigDecimal("0.00");
        BigDecimal paid = nz(actionPayable).add(nz(alreadyTopUp)).add(nz(commission));
        return floor.subtract(paid).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * 转化率冻结是否触发。入职未满两个完整月的新人不触发；第 3 个月起，上月与本月动作费合计达到 3,000 元
     * 且这两个月都没有审核通过的真实签约（S6）时触发。
     */
    public static boolean conversionFrozen(int priorLockedMonths, BigDecimal prevMonthAction, BigDecimal thisMonthAction,
                                           int approvedS6InTwoMonths, BigDecimal threshold) {
        if (priorLockedMonths < 2) return false;
        BigDecimal twoMonths = nz(prevMonthAction).add(nz(thisMonthAction));
        return twoMonths.compareTo(threshold) >= 0 && approvedS6InTwoMonths <= 0;
    }

    /**
     * 按人抽查的笔数：每名提交人的合格动作按 15% 抽取且至少 1 笔；
     * 其中有现场拜访或实地看仓的，这两类至少抽 3 笔（不足 3 笔全抽）。
     */
    public static int sampleSize(int approvedTotal, int approvedSiteVisits) {
        if (approvedTotal <= 0) return 0;
        int rate = (int) Math.ceil(approvedTotal * 0.15);
        int site = approvedSiteVisits > 0 ? Math.min(3, approvedSiteVisits) : 0;
        return Math.max(Math.max(1, rate), site);
    }

    private static boolean isBlank(Object value) {
        return value == null || String.valueOf(value).trim().isEmpty();
    }

    private static int sizeOf(Object value) {
        if (value instanceof Collection<?> collection) return collection.size();
        if (value instanceof Object[] array) return array.length;
        return isBlank(value) ? 0 : 1;
    }

    private static int intValue(Object value) {
        if (value instanceof Number number) return number.intValue();
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException notNumber) {
            return 0;
        }
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
