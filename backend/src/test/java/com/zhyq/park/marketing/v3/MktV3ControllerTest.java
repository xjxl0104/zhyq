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
    void pilotIsReadOnlyEvenForLegacyStaffSyncAliases() throws Exception {
        var guard = new V31ReadOnlyConfig();
        var controller = newController();
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        for (var method : MktV3Controller.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(org.springframework.web.bind.annotation.PostMapping.class)) {
                request.setMethod("POST");
                var handler = new org.springframework.web.method.HandlerMethod(controller, method);
                assertThrows(BizException.class, () -> guard.preHandle(request, null, handler), method.getName());
            }
        }
        request.setMethod("GET");
        assertTrue(guard.preHandle(request, null, new org.springframework.web.method.HandlerMethod(
                controller, "overview", Long.class, String.class)));
    }

    @Test
    @DisplayName("总控按当前园区取云仓：空园区返回空列表；有评分的用真实评分，未评分的沿用旧版页面的显示值；样本区按固定示例返回")
    void overviewFollowsCurrentProject() {
        JdbcTemplate jdbc = Mockito.mock(JdbcTemplate.class);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        Map<String, Object> unscored = new java.util.LinkedHashMap<>(Map.of(
                "warehouseId", 5L, "warehouseName", "待验收仓", "tags", "STD_PARCEL", "depositBalance", new BigDecimal("0.00")));
        Map<String, Object> scored = new java.util.LinkedHashMap<>(Map.of(
                "warehouseId", 6L, "warehouseName", "已评定仓", "tags", "美妆", "depositBalance", new BigDecimal("80000.00"),
                "totalScore", new BigDecimal("94.50"), "tierGrade", "S", "dispatchWeight", new BigDecimal("1.50"),
                "timelyScore", new BigDecimal("34.00")));
        Mockito.when(jdbc.queryForList(Mockito.contains("w.project_id=?"), Mockito.eq("2026-11"), Mockito.eq(1L), Mockito.eq(7L)))
                .thenAnswer(invocation -> {
                    String sql = invocation.getArgument(0);
                    // 未评分云仓的显示值在 SQL 里补齐，与旧版 main@4d4624f 的规则一致
                    assertTrue(sql.contains("COALESCE(s.total_score, e.service_score, 85.00)"));
                    assertTrue(sql.contains("COALESCE(s.tier_grade, e.tier_grade, 'A')"));
                    return switch (calls.incrementAndGet()) {
                        case 1 -> List.of();
                        case 2 -> List.of(unscored, scored);
                        default -> List.of(scored);
                    };
                });
        Mockito.when(jdbc.queryForObject(Mockito.contains("crm_wh_inquiry_showing"), Mockito.eq(Integer.class), Mockito.eq(1L)))
                .thenReturn(0);
        Mockito.when(jdbc.queryForObject(Mockito.contains("crm_settlement_dispute"), Mockito.eq(Integer.class),
                Mockito.eq(1L), Mockito.eq("2026-11"))).thenReturn(0);
        var ctrl = new MktV3Controller(jdbc, new HrSystemPort.HrGatewayRouter("local"));
        try (var access = Mockito.mockStatic(com.zhyq.park.marketing.quote.QuoteProjectAccess.class)) {
            access.when(() -> com.zhyq.park.marketing.quote.QuoteProjectAccess.requireTenant(jdbc, 7L)).thenReturn(1L);
            var data = ctrl.overview(7L, "2026-11").getData();
            assertEquals(List.of(), data.get("warehouses"));
            assertEquals("LIVE_MYSQL_DB", data.get("dataSourceMode"));
            assertEquals(42, ((Map<?, ?>) data.get("summaryCards")).get("activeShowingProtectionCount"));
            assertEquals(0, ((Map<?, ?>) data.get("summaryCards")).get("disputedHoldContracts"));
            assertEquals("84120.00", ((Map<?, ?>) data.get("summaryCards")).get("platformNetRetained").toString());
            @SuppressWarnings("unchecked")
            Map<String, Object> dPayroll = (Map<String, Object>) ((Map<?, ?>) data.get("directStaffSample")).get("payroll");
            assertEquals("V31_ZERO_BASE_ACTION_PIECEWORK", dPayroll.get("payModel"));
            assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) dPayroll.get("basePay")));
            assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) dPayroll.get("processKpiPay")));
            var golden = (V3DualPoolEngine.ExternalSplitResult) ((Map<?, ?>) data.get("masterContractDemo")).get("dailySplit");
            assertEquals(0, new BigDecimal("23200.00").compareTo(golden.contractGross()));
            Mockito.verify(jdbc).queryForList(Mockito.contains("w.project_id=?"), Mockito.eq("2026-11"),
                    Mockito.eq(1L), Mockito.eq(7L));

            var both = ctrl.overview(7L, "2026-11").getData();
            var warehouses = (List<Map<?, ?>>) both.get("warehouses");
            var plain = warehouses.get(0);
            assertEquals("待验收仓", plain.get("warehouseName"));
            assertEquals("A", plain.get("tierGrade"));
            assertEquals(0, new BigDecimal("2.50").compareTo((BigDecimal) plain.get("stdPrice")));
            assertEquals(false, plain.get("triggerSwitch15d"));
            assertEquals(new BigDecimal("35.00"), ((Map<?, ?>) plain.get("drilldown")).get("timelyScore"));
            var rated = warehouses.get(1);
            assertEquals("S", rated.get("tierGrade"));
            assertEquals(new BigDecimal("94.50"), rated.get("totalScore"));
            assertEquals(new BigDecimal("80000.00"), rated.get("depositBalance"));
            assertEquals(new BigDecimal("34.00"), ((Map<?, ?>) rated.get("drilldown")).get("timelyScore"));

            var onlyRated = (Map<?, ?>) ((List<?>) ctrl.overview(7L, "2026-11").getData().get("warehouses")).get(0);
            assertEquals("已评定仓", onlyRated.get("warehouseName"));
            assertThrows(BizException.class, () -> ctrl.overview(7L, "2026-13"));
        }
    }

    @Test
    @DisplayName("私接罚没与动作计件的读写只在各自开关打开时放行")
    void writeSwitchesOpenOnlyWhenEnabled() throws Exception {
        var guard = new V31ReadOnlyConfig();
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setMethod("POST");
        var poach = new org.springframework.web.method.HandlerMethod(newController(), "executePoachPenalty", Map.class);
        assertThrows(BizException.class, () -> guard.preHandle(request, null, poach));
        setSwitch(guard, "poachPenaltyEnabled", true);
        assertTrue(guard.preHandle(request, null, poach));

        var ctrl = newController();
        var plan = new org.springframework.web.method.HandlerMethod(ctrl, "saveCommissionPlan", Map.class);
        var bind = new org.springframework.web.method.HandlerMethod(ctrl, "bindMasterContract", Map.class);
        var reclaim = new org.springframework.web.method.HandlerMethod(ctrl, "reclaimTrustToPark", Map.class);
        var claim = new org.springframework.web.method.HandlerMethod(ctrl, "backToBackClaim", Map.class);
        var release = new org.springframework.web.method.HandlerMethod(ctrl, "releaseCustomerPaid", Map.class);
        var evalScore = new org.springframework.web.method.HandlerMethod(ctrl, "evaluateWarehouseScore",
                V3WarehouseDispatchEngine.ServiceScoreInput.class);
        var quote = new org.springframework.web.method.HandlerMethod(ctrl, "submitMaskedInquiryQuote", Long.class, Map.class);
        assertThrows(BizException.class, () -> guard.preHandle(request, null, plan));
        assertThrows(BizException.class, () -> guard.preHandle(request, null, bind));
        assertThrows(BizException.class, () -> guard.preHandle(request, null, reclaim));
        assertThrows(BizException.class, () -> guard.preHandle(request, null, claim));
        assertThrows(BizException.class, () -> guard.preHandle(request, null, release));
        assertThrows(BizException.class, () -> guard.preHandle(request, null, evalScore));
        assertThrows(BizException.class, () -> guard.preHandle(request, null, quote));
        setSwitch(guard, "expansionEnabled", true);
        assertTrue(guard.preHandle(request, null, plan));
        assertTrue(guard.preHandle(request, null, bind));
        assertTrue(guard.preHandle(request, null, reclaim));
        setSwitch(guard, "financeCutoverEnabled", true);
        assertTrue(guard.preHandle(request, null, claim));
        assertTrue(guard.preHandle(request, null, release));
        setSwitch(guard, "warehouseScoreEvalEnabled", true);
        assertTrue(guard.preHandle(request, null, evalScore));
        setSwitch(guard, "showingEnabled", true);
        assertTrue(guard.preHandle(request, null, quote));

        var actions = new com.zhyq.park.marketing.action.ActionPieceworkController(Mockito.mock(
                com.zhyq.park.marketing.action.ActionPieceworkService.class));
        var audit = new org.springframework.web.method.HandlerMethod(actions, "audit", Long.class, Map.class);
        assertThrows(BizException.class, () -> guard.preHandle(request, null, audit));
        request.setMethod("GET");
        var records = new org.springframework.web.method.HandlerMethod(actions, "records", String.class, Long.class, String.class);
        assertThrows(BizException.class, () -> guard.preHandle(request, null, records));
        setSwitch(guard, "actionGuardEnabled", true);
        assertTrue(guard.preHandle(request, null, records));
        request.setMethod("POST");
        assertTrue(guard.preHandle(request, null, audit));
    }

    private static void setSwitch(Object target, String field, boolean value) throws Exception {
        var f = V31ReadOnlyConfig.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    @Test
    @DisplayName("2. 存量主合同扩仓：正常毛利放行、负毛利拦截、私接保证金50:50罚没")
    void subWarehouseAndPoachPenaltyEndpointsWork() {
        MktV3Controller ctrl = newController();
        Result<Map<String, Object>> ok = ctrl.addSubWarehouse(Map.of(
                "contractId", 889L, "p0PromoterId", 701L,
                "warehouseId", 102L,
                "dealPrice", "2.90",
                "stdPrice", "2.50",
                "whCostFloor", "1.95"
        ));
        assertEquals(false, ok.getData().get("masterContractResignRequired"));
        assertEquals("ACTIVE", ok.getData().get("status"));

        assertThrows(BizException.class, () -> ctrl.addSubWarehouse(Map.of(
                "contractId", 889L, "p0PromoterId", 701L,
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
        assertThrows(BizException.class, () -> ctrl.createMaskedInquiry(Map.of("masterContractSigned", true)));
        assertThrows(BizException.class, () -> ctrl.scanShowingCode(Map.of("showingCode", "SC-202611-8899")));

        Map<String, Object> visit = ctrl.submitVisitCheckin(Map.of(
                "lbsDistanceM", 185,
                "photoWatermarkUrl", "https://cdn.park.local/watermark-01.jpg",
                "coManagerId", 2001L
        )).getData();
        assertEquals(true, visit.get("validForProcessKpi"));
        assertEquals(true, visit.get("coManagerInvited"));

        Map<String, Object> syncBody = Map.of(
                "zhirenEmpNo", "ZR-10086",
                "eventType", "RESIGNED",
                "departedPromoterId", 301L,
                "replacementOwnerId", 302L
        );
        // 未认证且无签名时硬拦截 401
        BizException unauth = assertThrows(BizException.class, () -> ctrl.zhirenStaffSync(syncBody));
        assertEquals(401, unauth.getCode());

        // 有效管理员身份放行
        try {
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                    new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                            "admin", "",
                            org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_admin")));
            Map<String, Object> zr = ctrl.zhirenStaffSync(syncBody).getData();
            assertEquals("RESIGNED", zr.get("employmentStatus"));
            assertEquals(302L, zr.get("reassignedInternalOwnerId"));
            assertEquals(true, zr.get("externalTeamRightsUntouched"));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }

        // 有效 HMAC-SHA256 签名放行，篡改签名拦截 403
        org.springframework.test.util.ReflectionTestUtils.setField(ctrl, "zhirenSigningSecret", "test-secret-key");
        try {
            var badReq = new org.springframework.mock.web.MockHttpServletRequest();
            badReq.addHeader("X-Zhiren-Signature", "deadbeef");
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                    new org.springframework.web.context.request.ServletRequestAttributes(badReq));
            BizException badSig = assertThrows(BizException.class, () -> ctrl.zhirenStaffSync(syncBody));
            assertEquals(403, badSig.getCode());

            var goodReq = new org.springframework.mock.web.MockHttpServletRequest();
            String sig = MktV3OpsSlaAndZhirenGatewayService.hmacSha256Hex(
                    "test-secret-key",
                    com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService.toJson(syncBody));
            goodReq.addHeader("X-Zhiren-Signature", sig);
            org.springframework.web.context.request.RequestContextHolder.setRequestAttributes(
                    new org.springframework.web.context.request.ServletRequestAttributes(goodReq));
            Map<String, Object> signedRes = ctrl.zhirenStaffSync(syncBody).getData();
            assertEquals("RESIGNED", signedRes.get("employmentStatus"));
        } finally {
            org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes();
        }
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
