package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 云仓自拓自接登记与月度剔除记录（对齐 ZHYQ-DEV-MKT-V3.1 第八章 3 日节点）。
 *
 * <p>仓表与推荐人表之间没有归属关联，系统不能自动判定某个仓是否为合同开发商自有仓。
 * 登记须由运营凭依据完成，并保留登记人、时间与依据说明。
 * 登记只影响登记之后发生的日结；此前的流水按原快照保留，不做回写。
 */
@Service
@RequiredArgsConstructor
public class SelfWarehouseService {

    static final String ACTION_FLAG = "contract.sub_warehouse.self_warehouse.flag";
    static final String ACTION_UNFLAG = "contract.sub_warehouse.self_warehouse.unflag";

    private final V3Mappers.ContractSubWarehouseMapper subWhMapper;
    private final V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    private final MktAuditService audit;
    private final ObjectMapper objectMapper;

    public record SelfWarehouseBinding(Long id, Long contractId, Long warehouseId, boolean selfWarehouse,
                                       String reason, String operator, LocalDateTime at) {}

    /** 登记或撤销自拓自接。依据说明必填，并写入审计日志。 */
    @Transactional
    public SelfWarehouseBinding mark(Long contractId, Long warehouseId, boolean selfWarehouse, String reason, String operator) {
        if (contractId == null || warehouseId == null) throw new BizException(400, "合同与分仓不能为空");
        var binding = subWhMapper.selectOne(new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                .eq(V3Entities.ContractSubWarehouse::getContractId, contractId)
                .eq(V3Entities.ContractSubWarehouse::getWarehouseId, warehouseId)
                .last("FOR UPDATE"));
        if (binding == null) throw new BizException("合同 " + contractId + " 未绑定分仓 " + warehouseId);
        String note = reason == null ? "" : reason.trim();
        if (note.isEmpty()) throw new BizException(selfWarehouse ? "登记自拓自接须填写依据说明" : "撤销自拓自接须填写依据说明");
        if (note.length() > 255) throw new BizException("依据说明不能超过 255 字");
        boolean before = binding.getIsSelfWarehouse() != null && binding.getIsSelfWarehouse() == 1;
        if (before == selfWarehouse) {
            throw new BizException(selfWarehouse ? "该分仓已登记为自拓自接" : "该分仓未登记为自拓自接");
        }
        var snapshot = new SelfWarehouseBinding(binding.getId(), contractId, warehouseId, before,
                binding.getSelfWarehouseReason(), binding.getSelfWarehouseBy(), binding.getSelfWarehouseAt());
        binding.setIsSelfWarehouse(selfWarehouse ? 1 : 0);
        binding.setSelfWarehouseReason(note);
        binding.setSelfWarehouseBy(operator);
        binding.setSelfWarehouseAt(LocalDateTime.now());
        subWhMapper.updateById(binding);
        var after = view(binding);
        audit.log(selfWarehouse ? ACTION_FLAG : ACTION_UNFLAG, "contract_sub_warehouse", binding.getId(),
                note, snapshot, after);
        return after;
    }

    public record SelfWarehouseStatementLine(Long contractId, Long warehouseId, int shipDays, int rawTickets,
                                             BigDecimal zeroedPool1, BigDecimal zeroedPool2) {}

    public record SelfWarehouseStatement(String month, List<SelfWarehouseStatementLine> lines,
                                         int rawTickets, BigDecimal zeroedPool1, BigDecimal zeroedPool2,
                                         int pendingManualReview) {}

    /**
     * 按月汇总自拓自接剔除记录。金额取自各仓各出库日的计算痕迹，每个出库日只计一次。
     * 同一出库日各行记录的剔除金额不一致时该日不计入合计，列入人工核对。
     */
    public SelfWarehouseStatement statement(String month) {
        YearMonth.parse(month);
        var rows = ledgerMapper.selectList(new LambdaQueryWrapper<V3Entities.CommissionV3Ledger>()
                .eq(V3Entities.CommissionV3Ledger::getSettleMonth, month)
                .in(V3Entities.CommissionV3Ledger::getPoolType, "BASE_POOL1", "BONUS_POOL2")
                .isNotNull(V3Entities.CommissionV3Ledger::getBizDate));
        Map<String, ShipDay> days = new LinkedHashMap<>();
        int pending = 0;
        for (var row : rows) {
            var node = parse(row.getCalcTraceJson());
            if (node == MISSING) {
                pending++;
                continue;
            }
            if (node == null || !node.path("refundReplay").path("selfWarehouse").asBoolean(false)) continue;
            String key = row.getContractId() + "|" + row.getWarehouseId() + "|" + row.getBizDate();
            // 剔除记录按真实出库票数统计；分口径之前的流水没有票数，沿用计佣单量
            int rawTickets = node.has("shippedTickets") ? node.path("shippedTickets").asInt(0) : node.path("rawTickets").asInt(0);
            BigDecimal pool1 = decimal(node, "selfWarehouseZeroedPool1");
            BigDecimal pool2 = decimal(node, "selfWarehouseZeroedPool2");
            ShipDay day = days.get(key);
            if (day == null) {
                days.put(key, new ShipDay(row.getContractId(), row.getWarehouseId(), rawTickets, pool1, pool2));
            } else if (day.rawTickets != rawTickets || day.pool1.compareTo(pool1) != 0 || day.pool2.compareTo(pool2) != 0) {
                day.consistent = false;
            }
        }
        Map<List<Long>, ShipDay> grouped = new LinkedHashMap<>();
        int tickets = 0;
        BigDecimal sum1 = BigDecimal.ZERO;
        BigDecimal sum2 = BigDecimal.ZERO;
        for (ShipDay day : days.values()) {
            if (!day.consistent) {
                pending++;
                continue;
            }
            ShipDay total = grouped.computeIfAbsent(List.of(day.contractId, day.warehouseId), k -> {
                ShipDay created = new ShipDay(day.contractId, day.warehouseId, 0, BigDecimal.ZERO, BigDecimal.ZERO);
                created.shipDays = 0;
                return created;
            });
            total.rawTickets += day.rawTickets;
            total.shipDays++;
            total.pool1 = total.pool1.add(day.pool1);
            total.pool2 = total.pool2.add(day.pool2);
        }
        List<SelfWarehouseStatementLine> lines = new ArrayList<>();
        for (ShipDay total : grouped.values()) {
            var line = new SelfWarehouseStatementLine(total.contractId, total.warehouseId, total.shipDays,
                    total.rawTickets, total.pool1, total.pool2);
            tickets += line.rawTickets();
            sum1 = sum1.add(line.zeroedPool1());
            sum2 = sum2.add(line.zeroedPool2());
            lines.add(line);
        }
        lines.sort(java.util.Comparator.comparing(SelfWarehouseStatementLine::contractId)
                .thenComparing(SelfWarehouseStatementLine::warehouseId));
        return new SelfWarehouseStatement(month, lines, tickets, sum1, sum2, pending);
    }

    private static final JsonNode MISSING = com.fasterxml.jackson.databind.node.MissingNode.getInstance();

    /** 计算痕迹无法解析时返回 MISSING，由调用方列入人工核对，不估算金额。 */
    private JsonNode parse(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readTree(json);
        } catch (Exception unreadable) {
            return MISSING;
        }
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        var value = node.path(field);
        return value.isNumber() ? value.decimalValue() : BigDecimal.ZERO;
    }

    private static final class ShipDay {
        final Long contractId;
        final Long warehouseId;
        int shipDays = 1;
        int rawTickets;
        BigDecimal pool1;
        BigDecimal pool2;
        boolean consistent = true;

        ShipDay(Long contractId, Long warehouseId, int rawTickets, BigDecimal pool1, BigDecimal pool2) {
            this.contractId = contractId;
            this.warehouseId = warehouseId;
            this.rawTickets = rawTickets;
            this.pool1 = pool1;
            this.pool2 = pool2;
        }
    }

    private static SelfWarehouseBinding view(V3Entities.ContractSubWarehouse binding) {
        return new SelfWarehouseBinding(binding.getId(), binding.getContractId(), binding.getWarehouseId(),
                binding.getIsSelfWarehouse() != null && binding.getIsSelfWarehouse() == 1,
                binding.getSelfWarehouseReason(), binding.getSelfWarehouseBy(), binding.getSelfWarehouseAt());
    }

    /** 当前仍登记为自拓自接的绑定；传入合同编号时只查该合同。 */
    public List<SelfWarehouseBinding> flagged(Long contractId) {
        return subWhMapper.selectList(new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                        .eq(contractId != null, V3Entities.ContractSubWarehouse::getContractId, contractId)
                        .eq(V3Entities.ContractSubWarehouse::getIsSelfWarehouse, 1))
                .stream().map(SelfWarehouseService::view).toList();
    }
}
