package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.engine.ChainNode;
import com.zhyq.park.marketing.engine.LadderResolver;
import com.zhyq.park.marketing.entity.*;
import com.zhyq.park.marketing.mapper.*;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 全民营销新规回归测试：
 * 1) 直营管理（直营经理 M1–M5 / 直营业务 D1–D5）由后台指定等级、停用移交校验与 P1–P4 强制绑定；
 * 2) P1/P2/P3 达标自动升级（含 P3→P4）；
 * 3) 升级前老合同永久锁定原职级分佣标准不变，升级后新签合同按新职级标准分佣。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MktDirectStaffAndAutoUpgradeTest {

    @Mock MktPromoterMapper promoterMapper;
    @Mock MktPromoterService promoterService;
    @Mock V3Mappers.PromoterTrackExtMapper trackExtMapper;
    @Mock V3Mappers.DirectGradeRuleMapper gradeRuleMapper;
    @Mock MktAuditService auditService;
    @Mock MktPositionMapper positionMapper;
    @Mock MktPositionHistoryMapper historyMapper;
    @Mock MktReferralOrderMapper orderMapper;
    @Mock MktPromoterCommissionMapper commissionMapper;
    @Mock MktSettleBatchMapper batchMapper;
    @Mock LadderResolver ladderResolver;
    @Mock MktCustomerPricingService pricingService;
    @Mock MktWithdrawalMapper withdrawalMapper;
    @Mock MktServiceContractMapper contractMapper;
    @Mock MktCustomerPricingMapper pricingMapper;
    @Mock ApplicationEventPublisher eventPublisher;

    @BeforeAll
    static void initMp() {
        MapperBuilderAssistant a = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> c : List.of(
                MktPromoter.class, MktPosition.class, MktPositionHistory.class, MktReferralOrder.class,
                MktPromoterCommission.class, MktServiceContract.class, MktCustomerPricing.class,
                V3Entities.PromoterTrackExt.class, V3Entities.DirectGradeRule.class)) {
            TableInfoHelper.initTableInfo(a, c);
        }
    }

    @Test
    @DisplayName("直营管理：管理员指定 M1-M5/D1-D5 等级，校验 P1-P4 只能绑定在职直营管理人员")
    void directStaffDesignationGradeUpdateAndMandatoryBinding() {
        MktDirectStaffService svc = new MktDirectStaffService(
                promoterMapper, promoterService, trackExtMapper, gradeRuleMapper, auditService);

        MktPromoter mgr = promoter(101L, "王海燕", "M2", 1);
        V3Entities.PromoterTrackExt mgrExt = new V3Entities.PromoterTrackExt();
        mgrExt.setPromoterId(101L);
        mgrExt.setStaffTrack("INT_M");
        mgrExt.setDirectGrade("M2");
        mgrExt.setEmploymentStatus("ACTIVE");

        MktPromoter p1 = promoter(201L, "张三", "P1", 1);
        MktPromoter p0 = promoter(202L, "仓管李", "P0", 1);

        when(promoterMapper.selectById(101L)).thenReturn(mgr);
        when(trackExtMapper.selectById(101L)).thenReturn(mgrExt);
        when(promoterMapper.selectById(201L)).thenReturn(p1);
        when(promoterMapper.selectById(202L)).thenReturn(p0);
        when(trackExtMapper.selectById(201L)).thenReturn(null);

        // 非法直营等级拦截
        assertThatThrownBy(() -> MktDirectStaffService.normalizeDirectGrade("X9"))
                .isInstanceOf(BizException.class).hasMessageContaining("M1–M5");

        // P0 驻仓客户经理不需要也不允许走外部 P1-P4 直营绑定
        assertThatThrownBy(() -> svc.bindDirectOwner(202L, 101L, "测试"))
                .isInstanceOf(BizException.class).hasMessageContaining("P1–P4");

        // 非直营人员不能作为归口直营管理
        when(trackExtMapper.selectById(202L)).thenReturn(null);
        assertThatThrownBy(() -> svc.bindDirectOwner(201L, 202L, "测试"))
                .isInstanceOf(BizException.class).hasMessageContaining("直营");

        // 正常绑定 P1 -> 直营经理 M2
        svc.bindDirectOwner(201L, 101L, "后台指定直营归口");
        ArgumentCaptor<V3Entities.PromoterTrackExt> cap = ArgumentCaptor.forClass(V3Entities.PromoterTrackExt.class);
        verify(trackExtMapper).insert(cap.capture());
        assertThat(cap.getValue().getPromoterId()).isEqualTo(201L);
        assertThat(cap.getValue().getStaffTrack()).isEqualTo("EXT_P");
        assertThat(cap.getValue().getInternalOwnerId()).isEqualTo(101L);

        // 管理员手动调整直营等级 M2 -> M4
        when(promoterMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        svc.updateDirectGrade(101L, "M4", "ZR-1001", "季度管理考核晋升");
        assertThat(mgrExt.getDirectGrade()).isEqualTo("M4");
        assertThat(mgrExt.getStaffTrack()).isEqualTo("INT_M");

        // 直营经理名下有 P1-P4 时，停用前未指定接任人必须拦截
        when(trackExtMapper.selectList(any(Wrapper.class))).thenReturn(List.of(cap.getValue()));
        assertThatThrownBy(() -> svc.updateEmploymentStatus(101L, "RESIGNED", null, "离职"))
                .isInstanceOf(BizException.class).hasMessageContaining("接任直营管理");
    }

    @Test
    @DisplayName("P1/P2/P3 自动升级（含 P3→P4）且升级前合同保持旧分佣标准、升级后新合同按新标准分佣")
    void autoUpgradeP1P2P3AndContractCommissionGrandfathering() {
        // 准备岗位表：P1=50%, P2=70%, P3=85%, P4=100%
        List<MktPosition> allPositions = List.of(
                pos("P1", "招商专员", 1, 50, 0, 0, 0, "50.00"),
                pos("P2", "高级招商主管", 2, 70, 1, 30_000L, 1, "70.00"),
                pos("P3", "资深招商经理", 3, 85, 3, 150_000L, 1, "85.00"),
                pos("P4", "招商事业部总监", 4, 100, 6, 450_000L, 1, "100.00")
        );
        when(positionMapper.selectList(any())).thenReturn(allPositions);
        when(positionMapper.selectList(isNull())).thenReturn(allPositions);

        // 成交伙伴 11L（初始 P1）挂在 P4(10L) 名下
        MktPromoter seller = promoter(11L, "招商专员小王", "P1", 1);
        seller.setParentId(10L);
        MktPromoter bossP4 = promoter(10L, "总监老丁", "P4", 1);

        // 1) 升级前签订老合同 #1001（尚未补全 chainSnapshot，但在升级前会被自动锁定为 P1=50%）
        MktServiceContract oldContract = new MktServiceContract();
        oldContract.setId(1001L);
        oldContract.setCustomerId(5001L);
        oldContract.setPartnerId(11L);
        oldContract.setStatus(5);

        when(contractMapper.selectList(any())).thenReturn(List.of(oldContract));
        when(promoterMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(ladderResolver.chainOf(seller)).thenAnswer(inv -> List.of(
                new ChainNode(seller.getId(), seller.getPositionCode(), 1, false),
                new ChainNode(bossP4.getId(), "P4", 1, false)
        ));
        when(ladderResolver.resolve(seller)).thenReturn(Map.of("P0", 0, "P1", 50, "P2", 70, "P3", 85, "P4", 100));

        // 捕获升级前冻结老合同的快照 JSON
        var frozenSnapshot = MktContractCommissionSnapshotHelper.buildSnapshot(seller, "P1", allPositions, ladderResolver);
        String oldSnapJson = MktContractCommissionSnapshotHelper.toJson(frozenSnapshot);

        MktPositionReviewService reviewSvc = new MktPositionReviewService(
                promoterMapper, positionMapper, historyMapper, orderMapper, auditService, eventPublisher);
        reviewSvc.setContractMapper(contractMapper);
        reviewSvc.setPricingMapper(pricingMapper);
        reviewSvc.setLadderResolver(ladderResolver);

        // 2) P1 达标自动升级 -> P2，同时验证先锁定老合同再升级
        boolean promotedToP2 = reviewSvc.evaluateAndPromoteV3(seller, 1, 35_000L);
        assertThat(promotedToP2).isTrue();
        assertThat(seller.getPositionCode()).isEqualTo("P2");
        verify(contractMapper, atLeastOnce()).update(isNull(), any(Wrapper.class));

        // 模拟老合同已保存升级前锁定快照（P1, 50%）
        oldContract.setPartnerPositionSnapshot("P1");
        oldContract.setCommissionRateSnapshot(new BigDecimal("50.00"));
        oldContract.setCommissionChainSnapshot(oldSnapJson);
        oldContract.setCommissionStandardLockedAt(LocalDateTime.now().minusMinutes(5));

        // 3) 升级后（此时 seller 已是 P2）签新合同 #1002 -> 按 P2(70%) 快照
        MktServiceContract newContract = new MktServiceContract();
        newContract.setId(1002L);
        newContract.setCustomerId(5002L);
        newContract.setPartnerId(11L);
        newContract.setStatus(5);
        var newSnapshot = MktContractCommissionSnapshotHelper.buildSnapshot(seller, "P2", allPositions, ladderResolver);
        newContract.setPartnerPositionSnapshot("P2");
        newContract.setCommissionRateSnapshot(new BigDecimal("70.00"));
        newContract.setCommissionChainSnapshot(MktContractCommissionSnapshotHelper.toJson(newSnapshot));
        newContract.setCommissionStandardLockedAt(LocalDateTime.now());

        // 4) 分别对老合同 #1001 和新合同 #1002 计佣 1000 元池，验证老合同仍按 50%(500元)，新合同按 70%(700元)！
        MktCommissionService commSvc = new MktCommissionService(
                orderMapper, commissionMapper, batchMapper, promoterMapper,
                ladderResolver, pricingService, auditService, eventPublisher, withdrawalMapper);
        commSvc.setContractMapper(contractMapper);

        when(promoterMapper.selectForUpdate(11L)).thenReturn(seller);
        when(orderMapper.selectOne(any())).thenReturn(null);
        when(orderMapper.insert(any(MktReferralOrder.class))).thenAnswer(inv -> {
            MktReferralOrder o = inv.getArgument(0);
            o.setId(o.getSourceId());
            return 1;
        });
        when(contractMapper.selectById(1001L)).thenReturn(oldContract);
        when(contractMapper.selectById(1002L)).thenReturn(newContract);

        List<MktPromoterCommission> inserted = new ArrayList<>();
        when(commissionMapper.insert(any(MktPromoterCommission.class))).thenAnswer(inv -> {
            inserted.add(inv.getArgument(0));
            return 1;
        });

        commSvc.createAndSplitInTransaction(new MktCommissionService.CommissionEvent(
                MktCommissionService.SOURCE_PLATFORM_FEE, "PF-OLD-1001", 1001L, 5001L, 11L, "A",
                new BigDecimal("100"), new BigDecimal("1000"), new BigDecimal("1000"),
                LocalDateTime.now(), LocalDateTime.now().plusDays(7), 1L, 1L));

        commSvc.createAndSplitInTransaction(new MktCommissionService.CommissionEvent(
                MktCommissionService.SOURCE_PLATFORM_FEE, "PF-NEW-1002", 1002L, 5002L, 11L, "A",
                new BigDecimal("100"), new BigDecimal("1000"), new BigDecimal("1000"),
                LocalDateTime.now(), LocalDateTime.now().plusDays(7), 1L, 1L));

        // 老合同 #1001：seller(11L) 仍拿 50% = 500.00，上级 P4(10L) 拿级差 50% = 500.00
        MktPromoterCommission oldSellerComm = inserted.stream()
                .filter(c -> Long.valueOf(1001L).equals(c.getReferralOrderId()) && Long.valueOf(11L).equals(c.getPromoterId()))
                .findFirst().orElseThrow();
        assertThat(oldSellerComm.getPositionCode()).isEqualTo("P1");
        assertThat(oldSellerComm.getAmount()).isEqualByComparingTo("500.00");

        // 新合同 #1002：seller(11L) 按新职级 P2 拿 70% = 700.00，上级 P4(10L) 拿级差 30% = 300.00
        MktPromoterCommission newSellerComm = inserted.stream()
                .filter(c -> Long.valueOf(1002L).equals(c.getReferralOrderId()) && Long.valueOf(11L).equals(c.getPromoterId()))
                .findFirst().orElseThrow();
        assertThat(newSellerComm.getPositionCode()).isEqualTo("P2");
        assertThat(newSellerComm.getAmount()).isEqualByComparingTo("700.00");

        // 5) 继续验证 P2→P3 与 P3→P4 自动升级
        when(contractMapper.selectList(any())).thenReturn(List.of());
        assertThat(reviewSvc.evaluateAndPromoteV3(seller, 3, 160_000L)).isTrue();
        assertThat(seller.getPositionCode()).isEqualTo("P3");

        assertThat(reviewSvc.evaluateAndPromoteV3(seller, 6, 460_000L)).isTrue();
        assertThat(seller.getPositionCode()).isEqualTo("P4");
    }

    private static MktPromoter promoter(Long id, String name, String code, int status) {
        MktPromoter p = new MktPromoter();
        p.setId(id);
        p.setName(name);
        p.setPhone("13800000" + id);
        p.setPositionCode(code);
        p.setStatus(status);
        p.setTenantId(1L);
        return p;
    }

    private static MktPosition pos(String code, String name, int sort, int sharePct,
                                   int clients, long orders90d, int autoEnabled, String defaultRate) {
        MktPosition p = new MktPosition();
        p.setCode(code);
        p.setName(name);
        p.setSort(sort);
        p.setSharePct(sharePct);
        p.setPromoteClients(clients);
        p.setPromoteOrders90d(orders90d);
        p.setAutoPromoteEnabled(autoEnabled);
        p.setDefaultCommissionRate(new BigDecimal(defaultRate));
        return p;
    }
}
