package com.zhyq.park.auth;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.zhyq.park.auth.mapper.AuthQueryMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktCredential;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.mapper.*;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.entity.SysMenu;
import com.zhyq.park.system.mapper.SysUserMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtLiveIdentityTest {
    private static final String SECRET = "live-identity-test-secret-more-than-32-bytes";
    SysUserMapper users = mock(SysUserMapper.class);
    AuthQueryMapper permissions = mock(AuthQueryMapper.class);
    MktPromoterMapper promoters = mock(MktPromoterMapper.class);
    MktWarehouseMapper warehouses = mock(MktWarehouseMapper.class);
    MktCredentialMapper credentials = mock(MktCredentialMapper.class);
    com.zhyq.park.marketing.admin.MktAccountControl control = mock(com.zhyq.park.marketing.admin.MktAccountControl.class);
    MktWarehouseContactMapper warehouseContacts = mock(MktWarehouseContactMapper.class);
    com.zhyq.park.tenant.mapper.BizTenantMapper tenants = mock(com.zhyq.park.tenant.mapper.BizTenantMapper.class);
    com.zhyq.park.tenant.mapper.TenantStaffMapper tenantStaff = mock(com.zhyq.park.tenant.mapper.TenantStaffMapper.class);
    JwtAccountService accounts = new JwtAccountService(users, permissions, promoters, warehouses, credentials, control, warehouseContacts, tenants, tenantStaff);
    JwtService jwt = new JwtService(SECRET, 3600, accounts);
    SysUser user;

    @BeforeEach void setup() {
        when(control.state(anyString(), anyLong())).thenReturn(new com.zhyq.park.marketing.admin.MktAccountControl.State(false, false, 0));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), MktCredential.class);
        user = new SysUser(); user.setId(1L); user.setUsername("ops"); user.setStatus(1); user.setPassword("hash-before-reset");
        when(users.selectById(1L)).thenReturn(user);
        when(permissions.selectRoleCodesByUserId(1L)).thenReturn(List.of("admin"));
        when(permissions.selectPermsByUserId(1L)).thenReturn(List.of("system:user:edit"));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void warehouseContactRoleAndRevisionAreRecheckedAndOldSharedTokenRejected() throws Exception {
        var warehouse=new MktWarehouse(); warehouse.setId(11L);warehouse.setJoinStatus(5);warehouse.setPhone("13800138000");
        when(warehouses.selectById(11L)).thenReturn(warehouse);
        var contact=new com.zhyq.park.marketing.entity.MktWarehouseContact();contact.setId(5L);contact.setWarehouseId(11L);contact.setName("张三");contact.setPhone("13900139000");contact.setRole("member");contact.setStatus(1);contact.setAuthRevision(0L);
        when(warehouseContacts.selectById(5L)).thenReturn(contact);
        String token=jwt.issueForIdentity("wh_contact",5L);
        assertThat(authenticate(token,"/wh/v1/dashboard").getName()).isEqualTo("wh:11:contact:5");
        assertThat(authenticate(token,"/wh/v1/dashboard").getAuthorities()).extracting(Object::toString).contains("ROLE_WH_MEMBER").doesNotContain("ROLE_WH_OWNER");
        contact.setStatus(0);assertThat(authenticate(token,"/wh/v1/dashboard")).isNull();
        contact.setStatus(1);contact.setAuthRevision(2L);assertThat(authenticate(token,"/wh/v1/dashboard")).isNull();
        assertThat(authenticate(jwt.issueForIdentity("wh_contact",5L),"/wh/v1/dashboard")).isNotNull();
        assertThat(authenticate(jwt.issueForIdentity("wh",11L),"/wh/v1/dashboard")).isNull();
        String current=jwt.issueForIdentity("wh_contact",5L);contact.setPhone("13700137000");assertThat(authenticate(current,"/wh/v1/dashboard")).isNull();
    }

    @Test void parkIdentitiesOnlyReachParkApiAndFollowArchiveChanges() throws Exception {
        var tenant = new com.zhyq.park.tenant.entity.BizTenant(); tenant.setId(21L); tenant.setName("星辰云仓"); tenant.setStatus(1); tenant.setPhone("13800138021");
        when(tenants.selectById(21L)).thenReturn(tenant);
        var staff = new com.zhyq.park.tenant.entity.TenantStaff(); staff.setId(31L); staff.setTenantRefId(21L); staff.setName("李四"); staff.setPhone("13900139031"); staff.setStatus(1);
        when(tenantStaff.selectById(31L)).thenReturn(staff);

        String contactToken = jwt.issueForIdentity("pk_tenant", 21L);
        assertThat(authenticate(contactToken, "/pk/v1/overview").getAuthorities()).extracting(Object::toString).contains("ROLE_PK", "ROLE_PK_TENANT");
        assertThat(authenticate(contactToken, "/iot/alarm/page")).isNull();
        assertThat(authenticate(contactToken, "/mp/v1/me")).isNull();
        tenant.setPhone("13800138099");
        assertThat(authenticate(contactToken, "/pk/v1/overview")).isNull();

        String staffToken = jwt.issueForIdentity("pk_tstaff", 31L);
        assertThat(authenticate(staffToken, "/pk/v1/overview").getName()).isEqualTo("pk_tstaff:31");
        staff.setStatus(0);
        assertThat(authenticate(staffToken, "/pk/v1/overview")).isNull();
        staff.setStatus(1); staff.setValidEnd(java.time.LocalDate.now().minusDays(1));
        assertThatThrownBy(() -> jwt.issueForIdentity("pk_tstaff", 31L)).isInstanceOf(BizException.class);
        staff.setValidEnd(null); tenant.setStatus(2);
        assertThatThrownBy(() -> jwt.issueForIdentity("pk_tstaff", 31L)).isInstanceOf(BizException.class);

        user.setPhone("13700137001");
        String employee = jwt.issueForIdentity("pk_staff", 1L);
        assertThat(authenticate(employee, "/pk/v1/iot").getAuthorities()).extracting(Object::toString)
                .contains("ROLE_PK_STAFF").doesNotContain("ROLE_admin", "system:user:edit");
        assertThat(authenticate(employee, "/system/user/page")).isNull();
        user.setPassword("hash-after-reset");
        assertThat(authenticate(employee, "/pk/v1/iot")).isNull();
        assertThat(authenticate(jwt.issueForIdentity("admin", 1L), "/pk/v1/iot")).isNull();
    }

    @Test void marketingDisableAndRestoreNeverReviveOldTokens() {
        MktPromoter p = new MktPromoter(); p.setId(7L); p.setStatus(1);
        when(promoters.selectById(7L)).thenReturn(p);
        String old = jwt.issueForIdentity("mp", 7L);
        assertThat(jwt.authenticate(jwt.parse(old))).isNotNull();
        when(control.state("mp",7L)).thenReturn(new com.zhyq.park.marketing.admin.MktAccountControl.State(false,true,1));
        assertThatThrownBy(() -> jwt.authenticate(jwt.parse(old))).isInstanceOf(BizException.class);
        when(control.state("mp",7L)).thenReturn(new com.zhyq.park.marketing.admin.MktAccountControl.State(false,false,2));
        assertThatThrownBy(() -> jwt.authenticate(jwt.parse(old))).isInstanceOf(BizException.class);
        assertThat(jwt.authenticate(jwt.parse(jwt.issueForIdentity("mp",7L)))).isNotNull();
    }

    @Test void disablingAnAccountImmediatelyInvalidatesAnAlreadyIssuedJwt() throws Exception {
        String token = jwt.issueForIdentity("admin", 1L);
        assertThat(authenticate(token, "/system/user/page")).isNotNull();
        user.setStatus(0);
        assertThat(authenticate(token, "/system/user/page")).isNull();
        assertThatThrownBy(() -> jwt.issueForIdentity("admin", 1L)).isInstanceOf(BizException.class);
    }

    @Test void revokedRolesAndPermissionsAreNotRecoveredFromOldJwtClaims() throws Exception {
        String token = jwt.issueForIdentity("admin", 1L);
        when(permissions.selectRoleCodesByUserId(1L)).thenReturn(List.of());
        when(permissions.selectPermsByUserId(1L)).thenReturn(List.of());
        assertThat(authenticate(token, "/system/user/page").getAuthorities()).isEmpty();
    }

    @Test void thousandsOfGrantsKeepTokenCompactAndCurrentPermissionsAuthoritative() throws Exception {
        List<String> operations = IntStream.range(0, 2000)
                .mapToObj(i -> "business:resource" + i + ":query").toList();
        List<SysMenu> menus = IntStream.range(0, 1000).mapToObj(i -> {
            SysMenu menu = new SysMenu(); menu.setPath("/business/resource" + i); return menu;
        }).toList();
        when(permissions.selectPermsByUserId(1L)).thenReturn(operations);
        when(permissions.selectGrantedMenusByUserId(1L)).thenReturn(menus);
        String token = jwt.issueForIdentity("admin", 1L);
        assertThat(token.getBytes(StandardCharsets.US_ASCII)).hasSizeLessThan(1024);
        assertThat(jwt.parse(token)).doesNotContainKey("auth");
        assertThat(authenticate(token, "/system/user/page").getAuthorities())
                .extracting(Object::toString).hasSize(3001)
                .contains("ROLE_admin", "business:resource1999:query", "MENU:/business/resource999");

        when(permissions.selectRoleCodesByUserId(1L)).thenReturn(List.of());
        when(permissions.selectPermsByUserId(1L)).thenReturn(List.of("property:workorder:query"));
        when(permissions.selectGrantedMenusByUserId(1L)).thenReturn(List.of());
        assertThat(authenticate(token, "/property/workorder/page").getAuthorities())
                .extracting(Object::toString).containsExactly("property:workorder:query");
    }

    @Test void existingSignedTokenWithPermissionSnapshotStillUsesCurrentDatabasePermissions() throws Exception {
        var claims = jwt.parse(jwt.issueForIdentity("admin", 1L));
        String oldToken = Jwts.builder().claims(claims)
                .claim("auth", List.of("ROLE_admin", "finance:bill:query"))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
        when(permissions.selectRoleCodesByUserId(1L)).thenReturn(List.of());
        when(permissions.selectPermsByUserId(1L)).thenReturn(List.of("property:workorder:query"));
        assertThat(authenticate(oldToken, "/property/workorder/page").getAuthorities())
                .extracting(Object::toString).containsExactly("property:workorder:query");
    }

    @Test void passwordResetInvalidatesPreviousJwtWithoutExposingHashInClaims() throws Exception {
        String token = jwt.issueForIdentity("admin", 1L);
        assertThat(jwt.parse(token).toString()).doesNotContain("hash-before-reset");
        assertThat(jwt.parse(token).get("subjectType")).isEqualTo("admin");
        user.setPassword("hash-after-reset");
        assertThat(authenticate(token, "/system/user/page")).isNull();
        assertThat(authenticate(jwt.issueForIdentity("admin", 1L), "/system/user/page")).isNotNull();
    }

    @Test void backendUsernameCannotBecomePortalIdentity() throws Exception {
        user.setUsername("wh:11");
        assertThatThrownBy(() -> jwt.issueForIdentity("admin", 1L)).isInstanceOf(BizException.class);
        // A signed legacy subject plus a role claim is insufficient to select another identity namespace.
        String legacy = Jwts.builder().subject("wh:11").claim("uid", 1).claim("auth", List.of("ROLE_WH"))
                .expiration(new Date(System.currentTimeMillis() + 60000)).signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
        assertThat(authenticate(legacy, "/wh/v1/apply")).isNull();
    }

    @Test void portalStatusAndCredentialChangesInvalidateExistingSessions() throws Exception {
        MktPromoter partner = new MktPromoter(); partner.setId(7L); partner.setStatus(1);
        when(promoters.selectById(7L)).thenReturn(partner);
        String token = jwt.issueForIdentity("mp", 7L);
        assertThat(authenticate(token, "/mp/v1/me")).isNotNull();
        partner.setStatus(2);
        assertThat(authenticate(token, "/mp/v1/me")).isNull();
        assertThatThrownBy(() -> jwt.issueForIdentity("mp", 7L)).isInstanceOf(BizException.class);
        partner.setStatus(1);
        MktCredential password = new MktCredential(); password.setId(15L); password.setStatus(1);
        password.setUsername("partner"); password.setPasswordHash("new-password-hash");
        when(credentials.selectOne(any())).thenReturn(password);
        assertThat(authenticate(token, "/mp/v1/me")).isNull(); // first password setup also replaces existing sessions
        String configuredToken = jwt.issueForIdentity("mp", 7L);
        assertThat(authenticate(configuredToken, "/mp/v1/me")).isNotNull();
        password.setPasswordHash("changed-password-hash");
        assertThat(authenticate(configuredToken, "/mp/v1/me")).isNull();
        password.setStatus(0);
        assertThatThrownBy(() -> jwt.issueForIdentity("mp", 7L)).isInstanceOf(BizException.class);
    }

    @Test void warehouseTokenCannotCrossRolePathsAndExitedWarehouseIsRejected() throws Exception {
        MktWarehouse warehouse = new MktWarehouse(); warehouse.setId(11L); warehouse.setJoinStatus(5); warehouse.setPhone("13800138000");
        when(warehouses.selectById(11L)).thenReturn(warehouse);
        var owner=new com.zhyq.park.marketing.entity.MktWarehouseContact();owner.setId(5L);owner.setWarehouseId(11L);owner.setRole("owner");owner.setStatus(1);owner.setName("负责人");owner.setPhone("13800138000");
        when(warehouseContacts.selectById(5L)).thenReturn(owner);
        assertThat(authenticate(jwt.issueForIdentity("wh",11L),"/wh/v1/apply")).isNull();
        String token = jwt.issueForIdentity("wh_contact", 5L);
        assertThat(authenticate(token, "/wh/v1/apply").getName()).isEqualTo("wh:11:contact:5");
        assertThat(authenticate(token, "/mp/v1/me")).isNull();
        assertThat(authenticate(token, "/crm/customer/page")).isNull();
        assertThat(authenticate(token, "/other/wh/v1/apply")).isNull();
        warehouse.setJoinStatus(7);
        assertThat(authenticate(token, "/wh/v1/apply")).isNull();
    }

    private Authentication authenticate(String token, String path) throws Exception {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api" + path);
        request.setContextPath("/api"); request.addHeader("Authorization", "Bearer " + token);
        new JwtAuthFilter(jwt).doFilter(request, new MockHttpServletResponse(), (r, s) -> {});
        return SecurityContextHolder.getContext().getAuthentication();
    }
}
