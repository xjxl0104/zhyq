package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 伙伴可见进度：快照和追加历史一起提交，不记录内部备注或操作人个人信息。 */
@Service
@RequiredArgsConstructor
public class MktCustomerProgressService {
    private static final int HISTORY_LIMIT = 100;
    private final CustomerMapper customers;
    private final JdbcTemplate jdbc;

    @Transactional
    public void created(Long customerId) {
        record(requireLocked(customerId), 0, "客户需求已提交，等待服务对接", "submitted", "referral");
    }

    @Transactional
    public void transition(Long customerId, int percentage, String summary, String stage) {
        record(requireLocked(customerId), percentage, summary, stage, "system");
    }

    /**
     * V3.0 第六章图 6-1：商机 0% → 20% → 40% → 60% → 75% → 85% → 100% 七阶脱敏派仓状态机。
     * 包含 S/A 级云仓准入校验（拦截 B/C 冻结仓）与 P_deal &lt; P_std 时强制 75% 云仓负责人让利审批分支。
     */
    public record V3StageAdvanceResult(
            Long customerId,
            int resolvedPercentage,
            String stageCode,
            boolean maskedForWarehouse,
            String publicSummary
    ) {}

    @Transactional
    public V3StageAdvanceResult advanceV3SevenStage(
            Long customerId,
            int targetPct,
            String warehouseTierGrade,
            BigDecimal stdPrice,
            BigDecimal dealPrice,
            Boolean whOwnerDiscountApproved
    ) {
        Customer customer = requireLocked(customerId);
        return switch (targetPct) {
            case 0 -> {
                String msg = "0% 源头建档锁客（信用代码+手机号双唯一防撞，直锁90天）";
                record(customer, 0, msg, "v3_0_filed", "system");
                yield new V3StageAdvanceResult(customerId, 0, "v3_0_filed", true, msg);
            }
            case 20 -> {
                if ("B".equalsIgnoreCase(warehouseTierGrade) || "C".equalsIgnoreCase(warehouseTierGrade)) {
                    throw new BizException("20% 选仓拦截：B级整改冻结仓与C级熔断仓严禁派入新商机，请选择S/A级云仓");
                }
                String msg = "20% 匹配全国S/A级高分合规云仓池完成";
                record(customer, 20, msg, "v3_20_sa_matched", "system");
                yield new V3StageAdvanceResult(customerId, 20, "v3_20_sa_matched", true, msg);
            }
            case 40 -> {
                String msg = "40% 已向目标云仓P0发送《加密脱敏询价单》（主签前屏蔽客户实名与电话）";
                record(customer, 40, msg, "v3_40_masked_inquiry", "system");
                yield new V3StageAdvanceResult(customerId, 40, "v3_40_masked_inquiry", true, msg);
            }
            case 60 -> {
                String msg = "60% 驻仓P0已完成2h内响应核价，生成一次性水印电子带看码";
                record(customer, 60, msg, "v3_60_p0_quoted", "system");
                yield new V3StageAdvanceResult(customerId, 60, "v3_60_p0_quoted", true, msg);
            }
            case 75, 85 -> {
                boolean isDiscount = stdPrice != null && dealPrice != null && dealPrice.compareTo(stdPrice) < 0;
                if (isDiscount) {
                    if (Boolean.FALSE.equals(whOwnerDiscountApproved)) {
                        String rollbackMsg = "75% 云仓负责人驳回低价让利申请，自动退回 20% 节点重新匹配其他S/A级云仓";
                        record(customer, 20, rollbackMsg, "v3_20_reselect_wh", "system");
                        yield new V3StageAdvanceResult(customerId, 20, "v3_20_reselect_wh", true, rollbackMsg);
                    }
                    if (!Boolean.TRUE.equals(whOwnerDiscountApproved)) {
                        String waitMsg = "75% 成交价低于标准价卡(P_deal < P_std)，待云仓负责人线上批准承担让利差价";
                        record(customer, 75, waitMsg, "v3_75_wh_discount_audit", "system");
                        yield new V3StageAdvanceResult(customerId, 75, "v3_75_wh_discount_audit", true, waitMsg);
                    }
                }
                if (targetPct == 75) {
                    String pass75 = "75% 价格与毛利红线核验通过，进入平台主合同拟定";
                    record(customer, 75, pass75, "v3_75_price_verified", "system");
                    yield new V3StageAdvanceResult(customerId, 75, "v3_75_price_verified", true, pass75);
                }
                String msg85 = "85% 平台主签《仓配服务主合同》并发起履约押金收款";
                record(customer, 85, msg85, "v3_85_master_signing", "system");
                yield new V3StageAdvanceResult(customerId, 85, "v3_85_master_signing", true, msg85);
            }
            case 100 -> {
                String msg100 = "100% 主合同生效且押金实收，正式向履约云仓解密客户信息并建ERP映射";
                record(customer, 100, msg100, "v3_100_signed_unmasked", "system");
                yield new V3StageAdvanceResult(customerId, 100, "v3_100_signed_unmasked", false, msg100);
            }
            default -> throw new BizException("非法的 V3 七阶商机状态节点: " + targetPct);
        };
    }

    @Transactional
    public void publish(Long customerId, String summary, Integer percentage, String source) {
        Customer customer = requireLocked(customerId);
        if (!StringUtils.hasText(summary) || summary.trim().length() > 500)
            throw new BizException("请填写可向伙伴公开的跟进进度（1–500 字）");
        boolean signed = Integer.valueOf(2).equals(customer.getStatus());
        if (customer.getWarehouseSalespersonId() != null) {
            int actual = stagePercentage(customer);
            if (percentage != null && percentage != actual) throw new BizException("已分配业务员的客户请按实际业务阶段更新进度");
            record(customer,actual,summary.trim(),"warehouse_sales_" + customer.getWarehouseSalesStage(),source);
            return;
        }
        if (percentage != null && (percentage < 0 || percentage > (signed ? 100 : 99)))
            throw new BizException("未签约客户进度可填写 0–99%，签约后自动更新为 100%");
        int next = signed ? 100 : percentage == null ? Math.min(currentPercentage(customer), 99) : percentage;
        record(customer, next, summary.trim(), signed ? "signed" : "following", source);
    }

    public Map<String,Object> view(Customer customer) {
        Map<String,Object> out = new HashMap<>();
        out.put("progressPercentage", currentPercentage(customer));
        List<Map<String,Object>> history = jdbc.query(
                "SELECT id,percentage,summary,stage,source,create_time FROM crm_customer_progress_history "
                        + "WHERE customer_id=? AND tenant_id=? ORDER BY create_time DESC,id DESC LIMIT " + (HISTORY_LIMIT + 1),
                (rs,n) -> {
                    Map<String,Object> row = new HashMap<>();
                    row.put("id", rs.getLong("id")); row.put("percentage", rs.getObject("percentage", Integer.class));
                    row.put("summary", rs.getString("summary")); row.put("stage", rs.getString("stage"));
                    row.put("source", rs.getString("source"));
                    row.put("createdAt", rs.getTimestamp("create_time").toLocalDateTime());
                    return row;
                }, customer.getId(), tenant(customer));
        out.put("progressHistory", history.size() > HISTORY_LIMIT ? history.subList(0, HISTORY_LIMIT) : history);
        out.put("progressHistoryHasMore", history.size() > HISTORY_LIMIT);
        return out;
    }

    public static Integer requestPercentage(Object value) {
        if (value == null) return null;
        if (!(value instanceof Number)) throw new BizException("服务进度必须是整数百分比");
        try { return new BigDecimal(value.toString()).intValueExact(); }
        catch (ArithmeticException | NumberFormatException e) { throw new BizException("服务进度必须是整数百分比"); }
    }

    public static int stagePercentage(Customer customer) {
        if (customer.getWarehouseSalespersonId() != null) return Math.max(0, Math.min(5, customer.getWarehouseSalesStage() == null ? 0 : customer.getWarehouseSalesStage())) * 20;
        if (Integer.valueOf(2).equals(customer.getStatus())) return 100;
        if (Integer.valueOf(MktCustomerAssignmentService.ACCEPTED).equals(customer.getWarehouseAssignmentStatus())) return 60;
        if (Integer.valueOf(MktCustomerAssignmentService.PENDING).equals(customer.getWarehouseAssignmentStatus())) return 30;
        return 0;
    }

    private int currentPercentage(Customer customer) {
        if (customer.getWarehouseSalespersonId() != null) return stagePercentage(customer);
        return customer.getProgressPercentage() == null ? stagePercentage(customer) : customer.getProgressPercentage();
    }

    private void record(Customer customer, int percentage, String summary, String stage, String source) {
        // Contract state is separate from fulfilment; signing must not jump a new workflow to shipped.
        if (customer.getWarehouseSalespersonId() != null) {
            percentage = stagePercentage(customer);
            if (percentage < 100 && "signed".equals(stage) && "system".equals(source))
                summary = "服务合同已签约生效，后续继续跟进入仓和发货";
        }
        LocalDateTime now = LocalDateTime.now();
        int changed = customers.update(null, new LambdaUpdateWrapper<Customer>()
                .eq(Customer::getId, customer.getId())
                .eq(customer.getVersion() != null, Customer::getVersion, customer.getVersion())
                .set(Customer::getProgressPercentage, percentage)
                .set(Customer::getPublicProgress, summary)
                .set(Customer::getProgressUpdatedAt, now).setSql("version = version + 1"));
        if (changed != 1) throw new BizException(409, "客户进度已变化，请刷新后重试");
        if (jdbc.update("INSERT INTO crm_customer_progress_history(customer_id,tenant_id,percentage,summary,stage,source,create_time) "
                        + "VALUES (?,?,?,?,?,?,?)", customer.getId(), tenant(customer), percentage, summary, stage, source, now) != 1)
            throw new BizException("进度记录保存失败，请重试");
    }

    private Customer requireLocked(Long customerId) {
        Customer customer = customerId == null ? null : customers.selectForUpdate(customerId);
        if (customer == null) throw new BizException("客户不存在");
        return customer;
    }

    private static long tenant(Customer customer) {
        return customer.getTenantId() == null ? com.zhyq.park.common.config.MyMetaObjectHandler.DEFAULT_TENANT_ID : customer.getTenantId();
    }
}
