package com.zhyq.park.marketing.open;

import com.fasterxml.jackson.databind.JsonNode;
import com.zhyq.park.common.exception.BizException;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

/** Strict, versioned validation shared by single and batch ERP ingress (v1.1 + STD-09 v1.2). */
public final class ErpEventContract {
    private ErpEventContract() {}

    private static final Set<String> NW7_PREFIXES = Set.of("黑龙江", "吉林", "辽宁", "内蒙古", "青海", "甘肃", "宁夏");
    private static final Set<String> XZ_PREFIXES = Set.of("新疆", "西藏");

    public record Event(
            String eventId,
            String event,
            String orderNo,
            String warehouseCode,
            String customerCode,
            LocalDateTime occurredAt,
            int qty,
            int packages,
            String carrier,
            String destProvince,
            BigDecimal actualWeightKg,
            BigDecimal lengthCm,
            BigDecimal widthCm,
            BigDecimal heightCm,
            String boxCode,
            int protectiveBu) {

        public Event(String eventId, String event, String orderNo, String warehouseCode,
                     String customerCode, LocalDateTime occurredAt, int qty, int packages) {
            this(eventId, event, orderNo, warehouseCode, customerCode, occurredAt, qty, packages,
                    null, null, null, null, null, null, null, 0);
        }

        public boolean hasV12ShipmentExt() {
            return carrier != null || destProvince != null || actualWeightKg != null
                    || lengthCm != null || boxCode != null || protectiveBu > 0;
        }

        public boolean isNw7Flow() {
            if (destProvince == null) return false;
            return NW7_PREFIXES.stream().anyMatch(destProvince::startsWith);
        }

        public boolean isXzFlow() {
            if (destProvince == null) return false;
            return XZ_PREFIXES.stream().anyMatch(destProvince::startsWith);
        }

        public BigDecimal volumetricWeightKg() {
            if (lengthCm == null || widthCm == null || heightCm == null
                    || lengthCm.signum() <= 0 || widthCm.signum() <= 0 || heightCm.signum() <= 0) {
                return null;
            }
            int divisor = 8000;
            if (carrier != null) {
                if (carrier.contains("顺丰")) divisor = 6000;
                else if (carrier.contains("邮政") && (isNw7Flow() || isXzFlow())) divisor = 5000;
            }
            return lengthCm.multiply(widthCm).multiply(heightCm)
                    .divide(BigDecimal.valueOf(divisor), 3, RoundingMode.HALF_UP);
        }

        public BigDecimal billableWeightKg() {
            BigDecimal vol = volumetricWeightKg();
            if (actualWeightKg == null) return vol;
            if (vol == null) return actualWeightKg;
            return actualWeightKg.max(vol);
        }
    }

    public record PalletDaily(
            String warehouseCode,
            String customerCode,
            LocalDate bizDate,
            BigDecimal palletCount,
            int returnOrderCount,
            BigDecimal vasAmount,
            String vasDetailJson) {}

    public static Event parseAndValidate(JsonNode n) {
        if (n == null || !n.isObject()) throw new BizException("BAD_PAYLOAD:事件必须是 JSON 对象");
        String eventId = text(n, "event_id");
        String event = text(n, "event");
        String orderNo = text(n, "order_no");
        String wh = text(n, "warehouse_code");
        String customer = text(n, "customer_code");
        String occurred = text(n, "occurred_at");
        if (eventId == null) eventId = event + ":" + orderNo + ":" + occurred;
        if (event == null || orderNo == null || wh == null || customer == null || occurred == null)
            throw new BizException("BAD_PAYLOAD: event、order_no、occurred_at、warehouse_code、customer_code 必填");
        if (eventId.length() > 128 || orderNo.length() > 64 || wh.length() > 64 || customer.length() > 64)
            throw new BizException("BAD_PAYLOAD: event_id 最多128字，订单/云仓/货主编码最多64字");
        if (!Set.of("order.created", "order.paid", "order.shipped", "order.returned", "order.refunded", "order.cancelled").contains(event))
            throw new BizException("BAD_PAYLOAD:未知事件 " + event);
        LocalDateTime time = parseTime(occurred);
        if (time.isAfter(LocalDateTime.now().plusMinutes(5)))
            throw new BizException("BAD_PAYLOAD: occurred_at 不能晚于当前时间");
        int qty = integer(n, "qty", event.equals("order.shipped") ? 0 : 1);
        int packages = integer(n, "packages", event.equals("order.shipped") ? 0 : 1);
        if (event.equals("order.shipped") && (qty <= 0 || packages <= 0))
            throw new BizException("BAD_PAYLOAD: shipped 的 qty/packages 必须为正数");
        JsonNode logNode = n.path("logistics");
        if (event.equals("order.shipped") && (!logNode.hasNonNull("tracking_no") || text(logNode, "tracking_no") == null))
            throw new BizException("BAD_PAYLOAD: shipped 事件必须带 logistics.tracking_no");
        String tracking = text(logNode, "tracking_no");
        if (tracking != null && tracking.length() > 64)
            throw new BizException("BAD_PAYLOAD: logistics.tracking_no 最多64字");
        if (n.hasNonNull("goods_amount")) {
            JsonNode money = n.get("goods_amount");
            if (!money.isNumber() || money.decimalValue().signum() < 0
                    || money.decimalValue().stripTrailingZeros().scale() > 2
                    || money.decimalValue().compareTo(new BigDecimal("999999999999.99")) > 0)
                throw new BizException("BAD_PAYLOAD: goods_amount 必须为非负金额且最多两位小数");
        }
        // STD-09 v1.2 可选包裹实重/尺寸/流向/箱号/防护BU字段校验（全空时 100% 兼容 v1.1）
        String carrier = limitedText(logNode, "carrier", 32);
        String destProvince = limitedText(logNode, "dest_province", 32);
        BigDecimal actualWeightKg = decimalField(logNode, "actual_weight_kg", 3, new BigDecimal("500"));
        BigDecimal lengthCm = decimalField(logNode, "length_cm", 2, new BigDecimal("500"));
        BigDecimal widthCm = decimalField(logNode, "width_cm", 2, new BigDecimal("500"));
        BigDecimal heightCm = decimalField(logNode, "height_cm", 2, new BigDecimal("500"));
        String boxCode = limitedText(logNode, "box_code", 32);
        int protectiveBu = logNode.isObject() ? integer(logNode, "protective_bu", 0) : 0;
        if (protectiveBu < 0 || protectiveBu > 10000)
            throw new BizException("BAD_PAYLOAD: logistics.protective_bu 须为 0~10000 的整数");

        return new Event(eventId, event, orderNo, wh, customer, time, qty, packages,
                carrier, destProvince, actualWeightKg, lengthCm, widthCm, heightCm, boxCode, protectiveBu);
    }

    public static PalletDaily parsePalletDaily(JsonNode n) {
        if (n == null || !n.isObject()) throw new BizException("BAD_PAYLOAD:日快照必须是 JSON 对象");
        String wh = limitedText(n, "warehouse_code", 64);
        String customer = limitedText(n, "customer_code", 64);
        String dateRaw = text(n, "biz_date");
        if (wh == null || customer == null || dateRaw == null || !n.hasNonNull("pallet_count"))
            throw new BizException("BAD_PAYLOAD: warehouse_code、customer_code、biz_date、pallet_count 必填");
        LocalDate bizDate;
        try { bizDate = LocalDate.parse(dateRaw); }
        catch (Exception e) { throw new BizException("BAD_PAYLOAD: biz_date 须为 YYYY-MM-DD"); }
        if (bizDate.isAfter(LocalDate.now().plusDays(1)))
            throw new BizException("BAD_PAYLOAD: biz_date 不能晚于明天");
        BigDecimal palletCount = decimalField(n, "pallet_count", 2, new BigDecimal("1000000"));
        int returnCount = integer(n, "return_order_count", 0);
        if (returnCount < 0) throw new BizException("BAD_PAYLOAD: return_order_count 不能为负数");
        BigDecimal vasAmount = n.hasNonNull("vas_amount")
                ? decimalField(n, "vas_amount", 4, new BigDecimal("999999999.9999")) : BigDecimal.ZERO;
        JsonNode detail = n.get("vas_detail");
        if (detail != null && !detail.isNull() && !detail.isObject())
            throw new BizException("BAD_PAYLOAD: vas_detail 须为 JSON 对象");
        String detailJson = detail == null || detail.isNull() ? null : detail.toString();
        return new PalletDaily(wh, customer, bizDate, palletCount, returnCount, vasAmount, detailJson);
    }

    private static String limitedText(JsonNode n, String field, int maxLen) {
        if (n == null || n.isMissingNode()) return null;
        String v = text(n, field);
        if (v != null && v.length() > maxLen)
            throw new BizException("BAD_PAYLOAD: " + field + " 最多" + maxLen + "字");
        return v;
    }

    private static BigDecimal decimalField(JsonNode n, String field, int maxScale, BigDecimal maxVal) {
        if (n == null || n.isMissingNode() || !n.hasNonNull(field)) return null;
        JsonNode v = n.get(field);
        if (!v.isNumber() || v.decimalValue().signum() < 0
                || v.decimalValue().stripTrailingZeros().scale() > maxScale
                || v.decimalValue().compareTo(maxVal) > 0)
            throw new BizException("BAD_PAYLOAD: " + field + " 必须为非负数值且最多" + maxScale + "位小数");
        return v.decimalValue();
    }

    private static String text(JsonNode n, String field) {
        if (n != null && n.hasNonNull(field) && !n.get(field).isTextual())
            throw new BizException("BAD_PAYLOAD: " + field + " 必须是字符串");
        return n != null && n.hasNonNull(field) && !n.get(field).asText().isBlank() ? n.get(field).asText().trim() : null;
    }
    private static int integer(JsonNode n, String field, int fallback) {
        if (!n.hasNonNull(field)) return fallback;
        if (!n.get(field).isIntegralNumber() || !n.get(field).canConvertToInt())
            throw new BizException("BAD_PAYLOAD: " + field + " 必须为有效整数");
        return n.get(field).intValue();
    }
    private static LocalDateTime parseTime(String value) {
        try { return OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime(); }
        catch (Exception e) { try { return LocalDateTime.parse(value.replace(' ', 'T')); } catch (Exception bad) { throw new BizException("BAD_PAYLOAD: occurred_at 格式错误"); } }
    }
}
