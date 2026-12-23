package com.zhyq.park.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.auth.mapper.AuthQueryMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktCredential;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.mapper.MktCredentialMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktWarehouseMapper;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Current database identity is authoritative; JWT roles are never used as an authorization snapshot. */
@Service
@RequiredArgsConstructor(onConstructor_ = @org.springframework.beans.factory.annotation.Autowired)
public class JwtAccountService {
    private final SysUserMapper users;
    private final AuthQueryMapper permissions;
    private final MktPromoterMapper promoters;
    private final MktWarehouseMapper warehouses;
    private final MktCredentialMapper credentials;
    private final com.zhyq.park.marketing.admin.MktAccountControl accountControl;
    private final com.zhyq.park.marketing.mapper.MktWarehouseContactMapper warehouseContacts;
    private final com.zhyq.park.tenant.mapper.BizTenantMapper tenants;
    private final com.zhyq.park.tenant.mapper.TenantStaffMapper tenantStaff;
    private final com.zhyq.park.iot.mapper.IotAccessTenantAccountMapper accessTenantAccounts;

    /** 只涉及后台/营销身份的旧调用方（含单元测试）沿用的构造方式；园区身份不可用。 */
    public JwtAccountService(SysUserMapper users, AuthQueryMapper permissions, MktPromoterMapper promoters,
                             MktWarehouseMapper warehouses, MktCredentialMapper credentials,
                             com.zhyq.park.marketing.admin.MktAccountControl accountControl,
                             com.zhyq.park.marketing.mapper.MktWarehouseContactMapper warehouseContacts) {
        this(users, permissions, promoters, warehouses, credentials, accountControl, warehouseContacts, null, null, null);
    }

    /** 兼容 9 参测试构造器 */
    public JwtAccountService(SysUserMapper users, AuthQueryMapper permissions, MktPromoterMapper promoters,
                             MktWarehouseMapper warehouses, MktCredentialMapper credentials,
                             com.zhyq.park.marketing.admin.MktAccountControl accountControl,
                             com.zhyq.park.marketing.mapper.MktWarehouseContactMapper warehouseContacts,
                             com.zhyq.park.tenant.mapper.BizTenantMapper tenants,
                             com.zhyq.park.tenant.mapper.TenantStaffMapper tenantStaff) {
        this(users, permissions, promoters, warehouses, credentials, accountControl, warehouseContacts, tenants, tenantStaff, null);
    }

    public record Account(String type, Long id, String subject, List<String> authorities, String credentialState) {
        @Override public String toString() { return "Account[type=" + type + ", id=" + id + "]"; }
    }

    public Account load(String type, Long id) {
        if (id == null || id <= 0) throw unavailable();
        if ("wh_contact".equals(type)) {
            var contact = warehouseContacts.selectById(id);
            if (contact == null || !Integer.valueOf(1).equals(contact.getStatus())
                    || contact.getWarehouseId() == null
                    || !("owner".equals(contact.getRole()) || "member".equals(contact.getRole()))) throw unavailable();
            // The parent's current account control and password revision remain authoritative.
            Account parent = load("wh", contact.getWarehouseId());
            var warehouse = warehouses.selectById(contact.getWarehouseId());
            if (warehouse == null || (warehouse.getProjectId() != null && !warehouse.getProjectId().equals(contact.getProjectId()))
                    || (warehouse.getTenantId() != null && !warehouse.getTenantId().equals(contact.getTenantId()))) throw unavailable();
            if (contact.getPhone() == null || !contact.getPhone().matches("^1\\d{10}$") || contact.getName() == null || contact.getName().isBlank()) throw unavailable();
            if ("owner".equals(contact.getRole()) && !java.util.Objects.equals(warehouse.getPhone(), contact.getPhone())) throw unavailable();
            String subject = "wh:" + contact.getWarehouseId() + ":contact:" + id;
            String state = parent.credentialState() + ":contact:" + id + ":" + contact.getRole()
                    + ":" + contact.getPhone() + ":" + contact.getOpenid() + ":" + contact.getAuthRevision();
            return new Account(type, id, subject, List.of("ROLE_WH",
                    "owner".equals(contact.getRole()) ? "ROLE_WH_OWNER" : "ROLE_WH_MEMBER"), state);
        }
        if ("tenant_access".equals(type)) {
            if (accessTenantAccounts == null) throw unavailable();
            var acct = accessTenantAccounts.selectById(id);
            if (acct == null || !Integer.valueOf(1).equals(acct.getStatus())) throw unavailable();
            String state = "tenant_access:" + id + ":" + acct.getUsername() + ":" + acct.getPasswordHash() + ":" + acct.getOrgRefId();
            return new Account(type, id, "tenant_access:" + id, List.of("ROLE_TENANT_ACCESS"), state);
        }
        if (type != null && type.startsWith("pk_")) return loadPark(type, id);
        if ("admin".equals(type)) {
            SysUser u = users.selectById(id);
            if (u == null || !Integer.valueOf(1).equals(u.getStatus()) || reservedUsername(u.getUsername())) throw unavailable();
            List<String> auth = new ArrayList<>();
            permissions.selectRoleCodesByUserId(id).stream().filter(s -> s != null && !s.isBlank())
                    .forEach(s -> auth.add("ROLE_" + s));
            permissions.selectPermsByUserId(id).stream().filter(s -> s != null && !s.isBlank()).forEach(auth::add);
            List<com.zhyq.park.system.entity.SysMenu> grantedMenus = permissions.selectGrantedMenusByUserId(id);
            if (grantedMenus == null) grantedMenus = List.of();
            grantedMenus.stream()
                    .map(com.zhyq.park.system.entity.SysMenu::getPath)
                    .filter(s -> s != null && !s.isBlank())
                    .map(s -> "MENU:/" + s.replaceAll("^/+", ""))
                    .forEach(auth::add);
            return new Account(type, id, u.getUsername(), List.copyOf(auth), "admin:" + id + ":" + u.getPassword());
        }
        var control = accountControl.state(type, id);
        if (control.disabled()) throw unavailable();
        String subject;
        if ("mp".equals(type)) {
            assertPromoterActive(promoters.selectById(id));
            subject = "mp:" + id;
        } else if ("wh".equals(type)) {
            assertWarehouseActive(warehouses.selectById(id));
            subject = "wh:" + id;
        } else throw unavailable();
        MktCredential credential = credentials.selectOne(new LambdaQueryWrapper<MktCredential>()
                .eq(MktCredential::getIdentityType, type).eq(MktCredential::getIdentityId, id));
        if (credential != null && !Integer.valueOf(1).equals(credential.getStatus())) throw unavailable();
        String state = credential == null ? "wechat-only" : credential.getId() + ":" + credential.getUsername() + ":" + credential.getPasswordHash();
        if (control.revision() > 0) state += ":control:" + control.revision();
        return new Account(type, id, subject, List.of("mp".equals(type) ? "ROLE_MP" : "ROLE_WH"), type + ":" + id + ":" + state);
    }

    /**
     * 园区服务小程序身份：物业员工(pk_staff = sys_user)、租户主联系人(pk_tenant = biz_tenant)、
     * 租户员工(pk_tstaff = biz_tenant_staff)。登录时用微信授权手机号匹配后台档案；
     * 档案停用、离职、手机号变更或员工密码变更后旧令牌立即失效。
     */
    private Account loadPark(String type, Long id) {
        if (tenants == null || tenantStaff == null) throw unavailable();
        switch (type) {
            case "pk_staff" -> {
                Account admin = load("admin", id);
                SysUser u = users.selectById(id);
                // 手机号或密码任一变化都会让旧令牌失效；账号密码登录的员工可以没有手机号。
                return new Account(type, id, "pk_staff:" + id, List.of("ROLE_PK", "ROLE_PK_STAFF"),
                        "pk:" + admin.credentialState() + ":" + (u.getPhone() == null ? "" : u.getPhone()));
            }
            case "pk_tenant" -> {
                var t = tenants.selectById(id);
                if (t == null || !Integer.valueOf(1).equals(t.getStatus()) || !validPhone(t.getPhone())) throw unavailable();
                return new Account(type, id, "pk_tenant:" + id, List.of("ROLE_PK", "ROLE_PK_TENANT"),
                        "pk_tenant:" + id + ":" + t.getPhone());
            }
            case "pk_tstaff" -> {
                var st = tenantStaff.selectById(id);
                if (st == null || !Integer.valueOf(1).equals(st.getStatus()) || !validPhone(st.getPhone())
                        || st.getTenantRefId() == null
                        || (st.getValidEnd() != null && st.getValidEnd().isBefore(java.time.LocalDate.now()))) throw unavailable();
                var t = tenants.selectById(st.getTenantRefId());
                if (t == null || !Integer.valueOf(1).equals(t.getStatus())) throw unavailable();
                return new Account(type, id, "pk_tstaff:" + id, List.of("ROLE_PK", "ROLE_PK_TENANT"),
                        "pk_tstaff:" + id + ":" + st.getTenantRefId() + ":" + st.getPhone());
            }
            default -> throw unavailable();
        }
    }

    private static boolean validPhone(String phone) { return phone != null && phone.matches("^1\\d{10}$"); }

    public static boolean reservedUsername(String username) {
        if (username == null || username.isBlank()) return true;
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("mp:") || normalized.startsWith("wh:");
    }

    public static void assertPromoterActive(MktPromoter p) {
        if (p == null || !(Integer.valueOf(1).equals(p.getStatus()) || Integer.valueOf(3).equals(p.getStatus())))
            throw new BizException(403, "伙伴账号不存在、已冻结或已退出，请联系园区运营");
    }

    public static void assertWarehouseActive(MktWarehouse w) {
        if (w == null || w.getJoinStatus() == null || w.getJoinStatus() < 1 || w.getJoinStatus() > 6)
            throw new BizException(403, "云仓档案不存在、已冻结待删除或已退出，请联系园区运营");
    }

    private static BizException unavailable() { return new BizException(401, "登录状态已失效，请重新登录"); }
}
