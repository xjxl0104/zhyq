package com.zhyq.park.parkapp;

import com.zhyq.park.auth.BusinessRouteAccess;
import com.zhyq.park.auth.JwtAccountService;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.mapper.SysUserMapper;
import com.zhyq.park.tenant.entity.BizTenant;
import com.zhyq.park.tenant.entity.TenantStaff;
import com.zhyq.park.tenant.mapper.BizTenantMapper;
import com.zhyq.park.tenant.mapper.TenantStaffMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 园区服务小程序的当前身份。
 * 物业员工沿用后台账号现有的菜单/按钮授权决定能看、能做什么；租户只看到本企业的数据。
 */
@Component
@RequiredArgsConstructor
public class ParkAppContext {
    private final JwtAccountService accounts;
    private final SysUserMapper users;
    private final BizTenantMapper tenants;
    private final TenantStaffMapper tenantStaff;

    public record Caps(boolean iot, boolean dispatch, boolean vehicles, boolean vehicleEnter, boolean vehicleLeave,
                       boolean visitorsAll, boolean visitorReserve, boolean visitorOps, boolean workordersAll,
                       boolean workorderVerify, boolean bills, boolean applicationsAll,
                       boolean decorationAll, boolean passAll,
                       boolean inspection, boolean inspectionCapture, boolean inspectionToOrder, boolean workorderHandle,
                       boolean readOnly) {
        /** 租户主联系人：本企业全部报修、申请、账单。 */
        static final Caps TENANT = new Caps(false, false, false, false, false, false, true, false, false, false, true, false, false, false,
                false, false, false, false, false);
        /** 租户员工（门禁花名册人员）：不看账单，报修和申请只看自己提交的。 */
        static final Caps TENANT_STAFF = new Caps(false, false, false, false, false, false, true, false, false, false, false, false, false, false,
                false, false, false, false, false);
        /** 小程序审核演示账号：能看园区设备、车辆、访客、工单、巡检，不能做任何写操作，也不看账款。 */
        static final Caps REVIEW = new Caps(true, false, true, false, false, true, false, false, true, false, false, false, false, false,
                true, false, false, false, true);
    }

    /** username：员工的后台账号（工单派单时记录的处理人），租户为空。 */
    public record Me(String type, Long id, boolean staff, Long tenantId, String tenantName, String name,
                     String username, String phone, Caps caps) {
        /** 只能看到自己提交的记录（租户员工）；记录的 create_by 即当前登录主体。 */
        public boolean ownRecordsOnly() { return "pk_tstaff".equals(type); }
        public String subject() { return type + ":" + id; }

        public Map<String, Object> view() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", staff ? "staff" : "tenant");
            m.put("role", switch (type) { case "pk_staff" -> "staff"; case "pk_tenant" -> "tenant"; default -> "tenantStaff"; });
            m.put("name", name);
            m.put("org", staff ? "园区物业" : tenantName);
            m.put("phone", phone == null || phone.length() != 11 ? "" : phone.substring(0, 3) + "****" + phone.substring(7));
            m.put("caps", caps);
            return m;
        }
    }

    public Me current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String subject = auth == null ? null : auth.getName();
        if (subject == null || !subject.startsWith("pk_") || subject.indexOf(':') < 0) throw new BizException(401, "请先登录园区服务");
        String type = subject.substring(0, subject.indexOf(':'));
        long id;
        try { id = Long.parseLong(subject.substring(subject.indexOf(':') + 1)); }
        catch (NumberFormatException e) { throw new BizException(401, "请先登录园区服务"); }
        return switch (type) {
            case "pk_staff" -> staff(id);
            case "pk_tenant" -> {
                BizTenant t = tenants.selectById(id);
                if (t == null) throw new BizException(401, "请先登录园区服务");
                yield new Me(type, id, false, t.getId(), t.getName(),
                        StringUtils.hasText(t.getContact()) ? t.getContact() : t.getName(), null, t.getPhone(), Caps.TENANT);
            }
            case "pk_tstaff" -> {
                TenantStaff st = tenantStaff.selectById(id);
                BizTenant t = st == null ? null : tenants.selectById(st.getTenantRefId());
                if (t == null) throw new BizException(401, "请先登录园区服务");
                yield new Me(type, id, false, t.getId(), t.getName(), st.getName(), null, st.getPhone(), Caps.TENANT_STAFF);
            }
            default -> throw new BizException(401, "请先登录园区服务");
        };
    }

    private Me staff(long id) {
        SysUser u = users.selectById(id);
        if (u == null) throw new BizException(401, "请先登录园区服务");
        String name = StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername();
        if (com.zhyq.park.parkapp.ParkReviewAccounts.isReviewOnly(u.getUsername()))
            return new Me("pk_staff", id, true, null, null, name, u.getUsername(), u.getPhone(), Caps.REVIEW);
        Set<String> g = Set.copyOf(accounts.load("admin", id).authorities());
        boolean decorationAll = can(g, "/service/decoration/page", "GET");
        boolean passAll = can(g, "/service/pass/page", "GET");
        Caps caps = new Caps(
                can(g, "/iot/alarm/page", "GET"),
                can(g, "/iot/alarm/1/confirm", "POST") && can(g, "/property/workorder", "POST"),
                can(g, "/acc/parking/page", "GET"),
                can(g, "/acc/parking/enter", "POST"),
                can(g, "/acc/parking/1/leave", "POST"),
                can(g, "/acc/visitor/page", "GET"),
                can(g, "/acc/visitor/reserve", "POST"),
                can(g, "/acc/visitor/1/checkin", "POST"),
                can(g, "/property/workorder/page", "GET"),
                can(g, "/property/workorder/1/verify", "POST"),
                // 后台账单接口另有方法级授权，这里取同一口径。
                g.contains("ROLE_admin") || (can(g, "/finance/bill/page", "GET") && g.contains("finance:bill:query")),
                decorationAll || passAll, decorationAll, passAll,
                // 日常巡检（设备/巡更/保洁/绿化）沿用后台巡检菜单授权。
                can(g, "/property/routine/tasks", "GET"),
                can(g, "/property/routine/tasks/1/items/1/capture", "POST"),
                can(g, "/property/routine/items/1/to-workorder", "POST"),
                can(g, "/property/workorder/1/accept", "POST"),
                false);
        return new Me("pk_staff", id, true, null, null, name, u.getUsername(), u.getPhone(), caps);
    }

    private static boolean can(Set<String> grants, String path, String method) {
        return BusinessRouteAccess.allowed(path, method, grants);
    }
}
