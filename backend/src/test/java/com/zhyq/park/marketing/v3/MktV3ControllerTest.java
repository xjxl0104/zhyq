package com.zhyq.park.marketing.v3;

import com.zhyq.park.auth.BusinessRouteAccess;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("V3.0 全国云仓总控控制器与路由权限集成测试")
class MktV3ControllerTest {

    private MktV3Controller newController() {
        JdbcTemplate jdbc = Mockito.mock(JdbcTemplate.class);
        HrSystemPort.HrGatewayRouter router = new HrSystemPort.HrGatewayRouter("local");
        return new MktV3Controller(jdbc, router);
    }

    @Test
    @DisplayName("1. 总控全景接口返回 S/A/B/C 云仓评分、多仓分摊、双角色工资单与同源下钻包")
    void overviewEndpointReturnsCompleteSameSourcePayload() {
        MktV3Controller ctrl = newController();
        Result<Map<String, Object>> res = ctrl.overview("2026-11");
        assertEquals(0, res.getCode());
        Map<String, Object> data = res.getData();
        assertEquals("ZHYQ-DEV-MKT-V3.0", data.get("manualVersion"));
        List<?> warehouses = (List<?>) data.get("warehouses");
        assertEquals(4, warehouses.size());

        Map<?, ?> demo = (Map<?, ?>) data.get("masterContractDemo");
        V3DualPoolEngine.ExternalSplitResult split = (V3DualPoolEngine.ExternalSplitResult) demo.get("dailySplit");
        assertEquals(new BigDecimal("23200.00"), split.contractGross());
    }

    @Test
    @DisplayName("2. 存量主合同扩仓：正常毛利放行、负毛利拦截、私接保证金50:50罚没")
    void subWarehouseAndPoachPenaltyEndpointsWork() {
        MktV3Controller ctrl = newController();
        Result<Map<String, Object>> ok = ctrl.addSubWarehouse(Map.of(
                "contractId", 889L,
                "warehouseId", 102L,
                "dealPrice", "2.90",
                "stdPrice", "2.50",
                "whCostFloor", "1.95"
        ));
        assertEquals(false, ok.getData().get("masterContractResignRequired"));
        assertEquals("ACTIVE", ok.getData().get("status"));

        assertThrows(BizException.class, () -> ctrl.addSubWarehouse(Map.of(
                "contractId", 889L,
                "warehouseId", 102L,
                "dealPrice", "1.80",
                "stdPrice", "2.50",
                "whCostFloor", "1.95"
        )));

        var pen = ctrl.executePoachPenalty(Map.of("depositBalance", "80000.00")).getData();
        assertEquals(new BigDecimal("40000.00"), pen.promoterCompensation50Pct());
        assertEquals(new BigDecimal("40000.00"), pen.platformRiskPool50Pct());
    }

    @Test
    @DisplayName("3. 小程序脱敏询价、带看扫码180天锁客、LBS 500m打卡与知人HR同步")
    void miniappAndZhirenGatewayEndpointsWork() {
        MktV3Controller ctrl = newController();
        Map<String, Object> inq = ctrl.createMaskedInquiry(Map.of(
                "leadSourceType", "SELF",
                "staffTrack", "EXT_P",
                "masterContractSigned", false,
                "companyName", "杭州丝路严选电子商务有限公司",
                "contactPhone", "13812345678",
                "category", "美妆护肤",
                "estDailyOrders", 4500
        )).getData();
        assertEquals("【平台主签前脱敏货主】", inq.get("companyName"));
        assertEquals(true, inq.get("masked"));
        assertTrue(String.valueOf(inq.get("showingCode")).startsWith("SC-"));

        var lock = ctrl.scanShowingCode(Map.of("showingCode", "SC-202611-8899")).getData();
        assertTrue(lock.protectUntil().isAfter(LocalDateTime.now().plusDays(179)));

        Map<String, Object> visit = ctrl.submitVisitCheckin(Map.of(
                "lbsDistanceM", 185,
                "photoWatermarkUrl", "https://cdn.park.local/watermark-01.jpg",
                "coManagerId", 2001L
        )).getData();
        assertEquals(true, visit.get("validForProcessKpi"));
        assertEquals(true, visit.get("coManagerInvited"));

        Map<String, Object> zr = ctrl.zhirenStaffSync(Map.of(
                "zhirenEmpNo", "ZR-10086",
                "eventType", "RESIGNED",
                "departedPromoterId", 301L,
                "replacementOwnerId", 302L
        )).getData();
        assertEquals("RESIGNED", zr.get("employmentStatus"));
        assertEquals(302L, zr.get("reassignedInternalOwnerId"));
        assertEquals(true, zr.get("externalTeamRightsUntouched"));
    }

    @Test
    @DisplayName("4. 业务路由RBAC守卫允许持有营销看板菜单或查询权限的角色访问V3总控")
    void businessRouteAccessAllowsMarketingRoles() {
        assertTrue(BusinessRouteAccess.allowed("/crm/marketing/v3/overview", "GET",
                Set.of("MENU:/crm/marketing/dashboard")));
        assertTrue(BusinessRouteAccess.allowed("/crm/marketing/v3/warehouse/poach-penalty", "POST",
                Set.of("crm:marketing:warehouse:edit")));
        assertFalse(BusinessRouteAccess.allowed("/crm/marketing/v3/warehouse/poach-penalty", "POST",
                Set.of("crm:marketing:dashboard:query")));
    }
}
