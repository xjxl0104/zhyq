package com.zhyq.park.auth;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessRouteAccessTest {
    @Test void parkMiniProgramIdentitiesStayInsideTheirOwnApi() {
        var park = java.util.Set.of("ROLE_PK", "ROLE_PK_STAFF");
        assertThat(BusinessRouteAccess.allowed("/pk/v1/iot", "GET", park)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/iot/alarm/page", "GET", park)).isFalse();
        assertThat(BusinessRouteAccess.allowed("/mp/v1/me", "GET", park)).isFalse();
        var employee = java.util.Set.of("MENU:/iot/alarm", "iot:alarm:query");
        assertThat(BusinessRouteAccess.allowed("/iot/alarm/page", "GET", employee)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/pk/v1/iot", "GET", employee)).isFalse();
    }

    @Test void quotationRoutesUseTheMatchingBusinessPermissions() {
        String card="/crm/marketing/quote/warehouses/2/rate-card";
        String comparison="/crm/marketing/quote/customers/3/comparison";
        var warehouse=Set.of("crm:marketing:warehouse:query");
        assertThat(BusinessRouteAccess.allowed(card,"GET",warehouse)).isTrue();
        assertThat(BusinessRouteAccess.allowed(card,"PUT",warehouse)).isFalse();
        assertThat(BusinessRouteAccess.allowed(comparison,"GET",warehouse)).isFalse();
        assertThat(BusinessRouteAccess.allowed(comparison,"GET",Set.of("crm:marketing:customer:query"))).isTrue();
    }
    private final Set<String> repair = Set.of("MENU:/property/workorder", "property:workorder:query",
            "property:workorder:edit");

    @Test void repairStaffCanUseWorkOrdersAndRequiredLocationLists() {
        assertThat(BusinessRouteAccess.allowed("/property/workorder/page", "GET", repair)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/property/workorder", "POST", repair)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/building/project/list", "GET", repair)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/building/building/list", "GET", repair)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/building/floor/list", "GET", repair)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/building/floor/12/plan", "GET", repair)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/pur/supplier/options", "GET", repair)).isTrue();
    }

    @Test void repairStaffCannotReadOrChangeOtherBusinessAreas() {
        for (String path : new String[]{"/dashboard/summary", "/crm/customer/page", "/finance/bill/page",
                "/system/user/page", "/building/building/12", "/pur/supplier/page"}) {
            assertThat(BusinessRouteAccess.allowed(path, "GET", repair)).as(path).isFalse();
        }
        assertThat(BusinessRouteAccess.allowed("/system/role", "DELETE", repair)).isFalse();
        assertThat(BusinessRouteAccess.allowed("/building/floor/12/plan", "PUT", repair)).isFalse();
    }

    @Test void activeRoleGrantsAndAdminRemainScoped() {
        assertThat(BusinessRouteAccess.allowed("/property/workorder/page", "GET", Set.of())).isFalse();
        assertThat(BusinessRouteAccess.allowed("/crm/customer/page", "GET", Set.of("crm:customer:query"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/system/user/page", "GET", Set.of("ROLE_admin"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/crm/customer/page", "GET", Set.of("ROLE_MP"))).isFalse();
        assertThat(BusinessRouteAccess.allowed("/mp/v1/me", "GET", Set.of("ROLE_MP"))).isTrue();
    }

    @Test void financeOverviewRetainsTheExistingReportApiBoundary() {
        String path = "/finance/report/overview";
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of("finance:report:query"))).isTrue();
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of("MENU:/finance/report"))).isTrue();
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of("finance:bill:query"))).isFalse();
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of("MENU:/finance/overview"))).isFalse();
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of())).isFalse();
    }

    @Test void contractCollectionSharesTheReportApiBoundary() {
        String path = "/finance/report/contract-collection";
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of("finance:report:query"))).isTrue();
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of("MENU:/finance/report"))).isTrue();
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of("finance:bill:query"))).isFalse();
        assertThat(BusinessRouteAccess.allowed(path, "GET", Set.of())).isFalse();
    }

    @Test void crossDepartmentApproversReachWithdrawalTaskEndpointsWhileSensitivePayoutApisStayGuarded() {
        Set<String> oaApprover = Set.of("MENU:/oa/approval");
        assertThat(BusinessRouteAccess.allowed("/crm/marketing/withdrawal/18", "GET", oaApprover)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/crm/marketing/withdrawal/18/approve", "POST", oaApprover)).isTrue();
        assertThat(BusinessRouteAccess.allowed("/crm/marketing/withdrawal/18/reject", "POST", oaApprover)).isTrue();
        // 收款明文账号解密与代申请仍受营销财务权限点严格保护
        assertThat(BusinessRouteAccess.allowed("/crm/marketing/withdrawal/18/pay-account", "GET", oaApprover)).isFalse();
        assertThat(BusinessRouteAccess.allowed("/crm/marketing/withdrawal/manual", "POST", oaApprover)).isFalse();
        // 小程序令牌在入口即被隔离，不能借此进入后台提现接口
        assertThat(BusinessRouteAccess.allowed("/crm/marketing/withdrawal/18", "GET", Set.of("ROLE_MP"))).isFalse();
    }

    @Test void leaseFeeEndpointsAllowRentPropertyAndSummaryMenus() {
        assertThat(BusinessRouteAccess.allowed("/energy/lease-fee/deposits", "GET", Set.of("MENU:/energy/deposit"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/lease-fee/overview", "GET", Set.of("MENU:/energy/rent"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/lease-fee/open", "POST", Set.of("MENU:/energy/property"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/lease-fee/1/notices", "GET", Set.of("MENU:/energy/summary"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/lease-fee/overview", "GET", Set.of("MENU:/energy/electric"))).isFalse();
        assertThat(BusinessRouteAccess.allowed("/energy/lease-fee/overview", "GET", Set.of())).isFalse();
    }

    @Test void retainedIotCategoryMenusCanCallDeviceApi() {
        assertThat(BusinessRouteAccess.allowed("/iot/device/page", "GET", Set.of("MENU:/iot/camera"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/iot/device/page", "GET", Set.of("MENU:/iot/parking"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/iot/device/page", "GET", Set.of("MENU:/iot/fire"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/iot/device/page", "GET", Set.of("MENU:/iot/alarm"))).isFalse();
    }

    @Test void simpleAndTemplateContractMenusAllowContractEndpoints() {
        assertThat(BusinessRouteAccess.allowed("/contract/simple/list", "GET", Set.of("MENU:/contract/simple"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/contract/template/list", "GET", Set.of("MENU:/contract/template"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/contract/simple/list", "GET", Set.of())).isFalse();
    }

    @Test void sealAndPeriodicTaskRoutesFollowScopedMenuPermissions() {
        assertThat(BusinessRouteAccess.allowed("/oa/seal/list", "GET", Set.of("MENU:/oa/seal"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/oa/seal", "POST", Set.of("MENU:/oa/seal"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/oa/seal/list", "GET", Set.of("MENU:/energy/summary"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/oa/seal/placement/UTILITY_NOTICE", "PUT", Set.of("MENU:/energy/summary"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/oa/seal", "POST", Set.of("MENU:/energy/summary"))).isFalse();
        assertThat(BusinessRouteAccess.allowed("/oa/seal/list", "GET", Set.of("MENU:/service/decoration"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/oa/periodic-task/board", "GET", Set.of("MENU:/oa/task"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/oa/periodic-task/log", "PUT", Set.of("MENU:/oa/task"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/oa/periodic-task/board", "GET", Set.of())).isFalse();
    }

    @Test void noticeHeaderProfileAndAiVerifyRoutesAllowEnergySummaryAndDepositMenus() {
        assertThat(BusinessRouteAccess.allowed("/energy/notice-header-profile", "GET", Set.of("MENU:/energy/summary"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/notice-header-profile", "POST", Set.of("MENU:/energy/summary"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/notice-header-profile", "DELETE", Set.of("MENU:/energy/deposit"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/notice-ai/verify-upload", "POST", Set.of("MENU:/energy/summary"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/lease-fee/contracts", "GET", Set.of("MENU:/energy/electric"))).isTrue();
        assertThat(BusinessRouteAccess.allowed("/energy/notice-header-profile", "POST", Set.of())).isFalse();
        assertThat(BusinessRouteAccess.allowed("/energy/notice-ai/verify-upload", "POST", Set.of())).isFalse();
    }
}
