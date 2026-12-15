package com.zhyq.park.parkapp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.zhyq.park.auth.JwtAccountService;
import com.zhyq.park.auth.JwtService;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.mp.MpAuthService;
import com.zhyq.park.marketing.password.PasswordAttemptLimiter;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.mapper.SysUserMapper;
import com.zhyq.park.tenant.entity.BizTenant;
import com.zhyq.park.tenant.entity.TenantStaff;
import com.zhyq.park.tenant.mapper.BizTenantMapper;
import com.zhyq.park.tenant.mapper.TenantStaffMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 园区服务登录：微信授权手机号 → 匹配后台已有档案（物业员工 / 租户主联系人 / 租户员工）。
 * 不自动注册；没有匹配档案时提示联系物业登记。一个手机号对应多个身份时全部返回，由用户选择。
 */
@Service
@RequiredArgsConstructor
public class ParkAppAuthService {
    public record Request(@JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String jsCode, String appId,
                          Boolean agreed, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String phoneCode,
                          String phone) {
        @Override public String toString() { return "ParkLoginRequest[credentials=REDACTED]"; }
    }

    static final String NOT_FOUND = "未找到该手机号的园区档案，请联系物业在后台登记手机号后再登录";

    private final MpAuthService wechat;
    private final PasswordAttemptLimiter limiter;
    private final JwtService jwt;
    private final SysUserMapper users;
    private final BizTenantMapper tenants;
    private final TenantStaffMapper tenantStaff;
    private final PasswordEncoder passwordEncoder;

    public record PasswordRequest(String username, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password, Boolean agreed) {
        @Override public String toString() { return "ParkPasswordLoginRequest[username=" + username + ", password=REDACTED]"; }
    }

    /** 物业员工用 dipark.tech 后台账号密码登录园区服务（与后台登录同一套账号、同一种密码校验）。 */
    public Map<String, Object> passwordLogin(PasswordRequest request, String remoteAddress) {
        limiter.check("pk-pwd:ip:" + remoteAddress, 30);
        if (request == null || !Boolean.TRUE.equals(request.agreed())) throw new BizException(400, "请先同意用户协议和隐私政策");
        String username = request.username() == null ? "" : request.username().trim();
        if (!StringUtils.hasText(username) || !StringUtils.hasText(request.password())) throw new BizException(400, "请输入账号和密码");
        limiter.check("pk-pwd:user:" + username.toLowerCase(java.util.Locale.ROOT), 10);
        if (JwtAccountService.reservedUsername(username)) throw new BizException(401, "账号或密码错误");
        SysUser u = users.selectOne(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username).last("limit 1"));
        if (u == null || !Integer.valueOf(1).equals(u.getStatus())
                || u.getPassword() == null || !passwordEncoder.matches(request.password(), u.getPassword())) {
            throw new BizException(401, "账号或密码错误");
        }
        String name = StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "staff");
        m.put("label", "园区物业 · " + name);
        m.put("token", jwt.issueForIdentity("pk_staff", u.getId()));
        return m;
    }

    public Map<String, Object> login(Request request, String remoteAddress) {
        limiter.check("pk-login:ip:" + remoteAddress, 30);
        if (request == null || !Boolean.TRUE.equals(request.agreed())) throw new BizException(400, "请先同意用户协议和隐私政策");
        if (!wechat.isMockLogin() && StringUtils.hasText(request.phone())) throw new BizException("真实模式必须使用微信手机号授权");
        var session = wechat.quickSession(request.jsCode(), request.appId());
        limiter.check("pk-login:" + session.openid(), 20);
        String phone = wechat.quickPhone(request.phoneCode(), request.phone());
        if (phone == null) throw new BizException("请先授权手机号");
        List<Map<String, Object>> identities = identities(phone);
        if (identities.isEmpty()) throw new BizException(403, NOT_FOUND);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("identities", identities);
        return result;
    }

    List<Map<String, Object>> identities(String phone) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (SysUser u : users.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getPhone, phone).eq(SysUser::getStatus, 1).orderByAsc(SysUser::getId).last("limit 5"))) {
            if (JwtAccountService.reservedUsername(u.getUsername())) continue;
            String name = StringUtils.hasText(u.getNickname()) ? u.getNickname() : u.getUsername();
            add(list, "pk_staff", u.getId(), "staff", "园区物业 · " + name);
        }
        for (BizTenant t : tenants.selectList(new LambdaQueryWrapper<BizTenant>()
                .eq(BizTenant::getPhone, phone).eq(BizTenant::getStatus, 1).orderByAsc(BizTenant::getId).last("limit 10"))) {
            add(list, "pk_tenant", t.getId(), "tenant", t.getName() + " · 联系人");
        }
        for (TenantStaff st : tenantStaff.selectList(new LambdaQueryWrapper<TenantStaff>()
                .eq(TenantStaff::getPhone, phone).eq(TenantStaff::getStatus, 1).orderByAsc(TenantStaff::getId).last("limit 10"))) {
            BizTenant t = st.getTenantRefId() == null ? null : tenants.selectById(st.getTenantRefId());
            if (t == null) continue;
            add(list, "pk_tstaff", st.getId(), "tenant", t.getName() + " · " + (StringUtils.hasText(st.getName()) ? st.getName() : "员工"));
        }
        return list;
    }

    private void add(List<Map<String, Object>> list, String type, Long id, String kind, String label) {
        String token;
        try { token = jwt.issueForIdentity(type, id); }
        catch (BizException e) { return; } // 档案不完整（停用、过期、手机号格式不对）时不提供该身份
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind); m.put("label", label); m.put("token", token);
        list.add(m);
    }
}
