package com.zhyq.park.auth;

import java.util.Set;

/**
 * Business-area boundary for controllers that predate method-level RBAC.
 * MENU authorities come from currently active database grants on every request.
 * Existing @PreAuthorize checks still apply after this coarse route check.
 */
public final class BusinessRouteAccess {
    private BusinessRouteAccess() {}

    public static boolean allowed(String rawPath, String method, Set<String> grants) {
        if (grants.contains("ROLE_admin")) return true;
        String path = rawPath.replaceAll("/+$", "");
        if (grants.contains("ROLE_MP")) return path.startsWith("/mp/v1/");
        if (grants.contains("ROLE_WH")) return path.startsWith("/wh/v1/");
        if (grants.contains("ROLE_PK")) return path.startsWith("/pk/v1/");
        if (grants.contains("ROLE_TENANT_ACCESS")) return path.startsWith("/tenant-portal/");
        if (path.startsWith("/auth/") || path.startsWith("/file/")
                || path.startsWith("/mp/v1/") || path.startsWith("/wh/v1/")
                || path.startsWith("/open/v1/")
                || ("POST".equals(method) && (path.equals("/mkt/open/zhiren/staff-sync")
                || path.equals("/open/mkt/zhiren/staff-sync")))) return true;
        if (path.startsWith("/pk/v1/")) return false;
        if ((path.equals("/suggestion") && "POST".equals(method))
                || path.equals("/building/project/list") || path.equals("/suggestion/mine")
                || path.startsWith("/suggestion/mine/")) return true;
        if (path.equals("/pur/supplier/options")
                || path.equals("/property/responsible-unit/options")) {
            if (workOrder(grants)) return true;
        }
        if ("GET".equals(method) && (path.equals("/building/building/list")
                || path.equals("/building/floor/list")) && workOrder(grants)) return true;
        if (path.startsWith("/building/floor/") && path.endsWith("/plan")
                && "GET".equals(method) && workOrder(grants)) return true;
        // 提现单工作流审批端点由 MktWithdrawalViewService / WorkflowAccessService 校验当前节点审批人资格，避免跨部门审批人无营销菜单时在审批中心 403
        if (("GET".equals(method) && (path.equals("/crm/marketing/withdrawal/page")
                || path.matches("^/crm/marketing/withdrawal/\\d+$")))
                || ("POST".equals(method) && path.matches("^/crm/marketing/withdrawal/\\d+/(approve|reject)$"))) {
            return true;
        }

        if (path.startsWith("/crm/marketing/quote/warehouses/")) {
            return switch (method) {
                case "GET" -> grants.contains("crm:marketing:warehouse:query");
                case "PUT" -> grants.contains("crm:marketing:warehouse:edit");
                default -> false;
            };
        }
        if (path.startsWith("/crm/marketing/quote/customers/"))
            return "GET".equals(method) && grants.contains("crm:marketing:customer:query");
        if (path.equals("/crm/marketing/public-sea") || path.startsWith("/crm/marketing/public-sea/")) {
            if ("GET".equals(method)) {
                return grants.contains("crm:marketing:public-sea:query")
                        || grants.contains("crm:marketing:customer:query")
                        || hasMenu(grants, "/crm/marketing/public-sea");
            }
            return grants.contains("crm:marketing:public-sea:edit")
                    || grants.contains("crm:marketing:customer:edit");
        }
        if (path.equals("/crm/marketing/direct-staff") || path.startsWith("/crm/marketing/direct-staff/")) {
            if ("GET".equals(method)) {
                return grants.contains("crm:marketing:promoter:query")
                        || anyMenu(grants, "/crm/marketing/promoter", "/crm/marketing/direct-mgmt",
                                "/crm/marketing/v3-direct-kpi");
            }
            return grants.contains("crm:marketing:promoter:edit");
        }
        if (path.equals("/crm/marketing/v3") || path.startsWith("/crm/marketing/v3/")) {
            if ("GET".equals(method)) {
                return grants.contains("crm:marketing:dashboard:query")
                        || grants.contains("crm:marketing:promoter:query")
                        || grants.contains("crm:marketing:customer:query")
                        || grants.contains("crm:marketing:warehouse:query")
                        || grants.contains("crm:marketing:contract:query")
                        || grants.contains("crm:marketing:settlement:query")
                        || grants.contains("crm:marketing:commission:query")
                        || grants.contains("crm:marketing:setting:query")
                        || anyMenu(grants, "/crm/marketing/dashboard", "/crm/marketing/promoter",
                                "/crm/marketing/direct-mgmt", "/crm/marketing/customer",
                                "/crm/marketing/direct-customer", "/crm/marketing/setting",
                                "/crm/marketing/v3-dispatch", "/crm/marketing/v3-direct-kpi",
                                "/crm/marketing/v3-actions", "/crm/marketing/v3-ledgers",
                                "/crm/marketing/v3-showings", "/crm/marketing/v3-mutex",
                                "/crm/marketing/v3-finance", "/crm/marketing/v3-warehouse-score",
                                "/crm/marketing/v3-self-warehouse");
            }
            return grants.contains("crm:marketing:promoter:edit")
                    || grants.contains("crm:marketing:warehouse:edit")
                    || grants.contains("crm:marketing:contract:edit")
                    || grants.contains("crm:marketing:settlement:edit")
                    || grants.contains("crm:marketing:settlement:pay")
                    || grants.contains("crm:marketing:setting:edit")
                    || grants.contains("crm:marketing:setting:config");
        }
        if (path.equals("/crm/marketing/connectors") || path.startsWith("/crm/marketing/connectors/")) {
            if ("GET".equals(method)) {
                return grants.contains("crm:marketing:setting:query")
                        || grants.contains("crm:marketing:public-sea:query")
                        || grants.contains("crm:marketing:customer:query")
                        || grants.contains("crm:marketing:settlement:query")
                        || grants.contains("crm:marketing:withdrawal:query");
            }
            return grants.contains("crm:marketing:setting:config")
                    || grants.contains("crm:marketing:public-sea:edit")
                    || grants.contains("crm:marketing:customer:edit")
                    || grants.contains("crm:marketing:settlement:edit")
                    || grants.contains("crm:marketing:withdrawal:audit");
        }

        String[] parts = path.split("/");
        if (parts.length < 2) return false;
        String area = parts[1];
        String resource = parts.length > 2 ? parts[2] : "";
        if ("dashboard".equals(area))
            return anyMenu(grants, "/dashboard", "/overview", "/data/center");
        if ("contract".equals(area))
            return anyMenu(grants, "/contract/list", "/contract/simple", "/contract/template",
                    "/contract/archive", "/contract/setting")
                    || hasPrefix(grants, "contract:");
        if ("budget".equals(area))
            return hasPrefix(grants, "budget:") || hasMenu(grants, "/budget/annual")
                    || hasMenu(grants, "/budget/monthly") || hasMenu(grants, "/budget/flow");
        if ("vas".equals(area))
            return hasPrefix(grants, "vas:") || hasMenu(grants, "/ops/value-added");
        if ("file".equals(area)) return true;
        String permPrefix = area + ":" + resource + ":";
        if ("crm".equals(area) && "marketing".equals(resource) && parts.length > 3)
            permPrefix = "crm:marketing:" + parts[3] + ":";
        if (hasPrefix(grants, permPrefix)) return true;

        String page = "/" + area + (resource.isEmpty() ? "" : "/" + resource);
        if (hasMenu(grants, page)) return true;
        if (parts.length > 3 && hasMenu(grants, page + "/" + parts[3])) return true;
        return switch (area + "/" + resource) {
            case "crm/inv-customer", "crm/map" -> anyMenu(grants, "/crm/inv-customer", "/crm/map", "/crm/channel", "/crm/lead")
                    || hasPrefix(grants, "crm:invCustomer:") || hasPrefix(grants, "crm:map:") || hasPrefix(grants, "crm:lead:");
            case "building/floor" -> hasMenu(grants, "/building/building")
                    || hasPrefix(grants, "building:floorPlan:");
            case "building/room" -> hasMenu(grants, "/building/room");
            case "tenant/info" -> hasMenu(grants, "/tenant/list") || hasPrefix(grants, "tenant:");
            case "finance/payment" -> hasMenu(grants, "/finance/cashier")
                    || hasPrefix(grants, "finance:payment:");
            case "finance/receivable" -> hasMenu(grants, "/finance/receivable-register")
                    || hasPrefix(grants, "receivable:");
            case "property/meeting" -> hasMenu(grants, "/property/meeting");
            case "property/check" -> anyMenu(grants, "/property/check-clean", "/property/check-green",
                    "/property/check-quality") || hasPrefix(grants, "property:check:");
            case "property/routine" -> anyMenu(grants, "/property/inspection", "/property/patrol",
                    "/property/check-clean", "/property/check-green", "/property/workorder-summary")
                    || hasPrefix(grants, "property:inspection:")
                    || hasPrefix(grants, "property:patrol:")
                    || hasPrefix(grants, "property:check:");
            case "property/feedback" -> hasMenu(grants, "/property/complaint")
                    || hasPrefix(grants, "property:feedback:");
            case "energy/stats-api" -> hasMenu(grants, "/energy/stats");
            case "energy/reading" -> hasMenu(grants, "/energy/meter");
            case "energy/fee-period" -> anyMenu(grants, "/energy/electric", "/energy/water",
                    "/energy/garbage", "/energy/summary");
            case "energy/lease-fee" -> anyMenu(grants, "/energy/contracts", "/energy/deposit", "/energy/rent",
                    "/energy/property", "/energy/summary")
                    || ("GET".equals(method) && path.equals("/energy/lease-fee/contracts")
                        && anyMenu(grants, "/energy/electric", "/energy/water", "/energy/garbage"));
            case "energy/notice-header-profile", "energy/notice-ai" -> anyMenu(grants,
                    "/energy/contracts", "/energy/deposit", "/energy/rent", "/energy/property",
                    "/energy/electric", "/energy/water", "/energy/garbage", "/energy/summary")
                    || hasPrefix(grants, "energy:feebill:");
            case "oa/seal" -> {
                if (hasMenu(grants, "/oa/seal") || hasPrefix(grants, "oa:seal:")) yield true;
                boolean canUseSeal = anyMenu(grants, "/energy/summary", "/energy/deposit", "/energy/rent", "/energy/property",
                        "/energy/electric", "/energy/water", "/energy/garbage", "/service/decoration")
                        || hasPrefix(grants, "energy:feebill:")
                        || hasPrefix(grants, "service:decoration:");
                yield canUseSeal && ("GET".equals(method) || path.startsWith("/oa/seal/placement/"));
            }
            case "oa/periodic-task" -> hasMenu(grants, "/oa/task") || hasPrefix(grants, "oa:task:");
            case "iot/device" -> anyMenu(grants, "/iot/camera", "/iot/access", "/iot/parking", "/iot/fire")
                    || hasPrefix(grants, "iot:device:");
            case "iot/access" -> anyMenu(grants, "/iot/access", "/iot/camera")
                    || hasPrefix(grants, "iot:access:") || hasPrefix(grants, "iot:device:");
            case "iot/parking" -> anyMenu(grants, "/iot/parking")
                    || hasPrefix(grants, "iot:parking:") || hasPrefix(grants, "iot:device:");
            case "service/product" -> hasMenu(grants, "/service/mall");
            case "space/", "space/room" -> hasMenu(grants, "/building/room") || hasPrefix(grants, "building:room:");
            case "app/", "app/vending", "vending/", "vending/machine" -> hasMenu(grants, "/app/center") || hasPrefix(grants, "vending:");
            case "pur/plan", "pur/request" -> anyMenu(grants, "/budget/plan-year", "/budget/plan-month")
                    || hasPrefix(grants, "pur:plan:") || hasPrefix(grants, "pur:request:");
            case "pur/supplier" -> hasMenu(grants, "/property/responsible-unit")
                    || hasPrefix(grants, "pur:supplier:") || hasPrefix(grants, "property:unit:");
            case "pur/supplier-contract" -> hasMenu(grants, "/property/responsible-unit")
                    || hasPrefix(grants, "pur:supplierContract:");
            case "workflow/", "workflow/definition" -> hasMenu(grants, "/budget/flow") || hasPrefix(grants, "workflow:");
            case "suggestion/manage" -> hasMenu(grants, "/suggestion/manage")
                    || grants.contains("suggestion:manage");
            case "todo/", "todo/page" -> hasMenu(grants, "/dashboard") || hasMenu(grants, "/oa/task");
            default -> false;
        };
    }

    private static boolean workOrder(Set<String> grants) {
        return hasMenu(grants, "/property/workorder") || hasPrefix(grants, "property:workorder:");
    }
    private static boolean hasMenu(Set<String> grants, String path) {
        return grants.contains("MENU:" + path);
    }
    private static boolean anyMenu(Set<String> grants, String... paths) {
        for (String path : paths) if (hasMenu(grants, path)) return true;
        return false;
    }
    private static boolean hasPrefix(Set<String> grants, String prefix) {
        return grants.stream().anyMatch(grant -> grant.startsWith(prefix));
    }
}
