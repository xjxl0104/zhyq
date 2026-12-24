package com.zhyq.park.iot.controller;

import com.zhyq.park.auth.JwtService;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.entity.IotAccessTenantAccount;
import com.zhyq.park.iot.hikvision.HikvisionAccessOrgAndPortalService;
import com.zhyq.park.iot.hikvision.HikvisionAccessOrgAndPortalService.TenantEnrollSubmitReq;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 园区租户门禁自助申报端（独立 JWT 身份 tenant_access，严格隔离仅可读写本企业绑定组织）。
 */
@Tag(name = "租户门禁自助端")
@RestController
@RequestMapping("/tenant-portal")
@RequiredArgsConstructor
public class TenantAccessPortalController {

    private final HikvisionAccessOrgAndPortalService orgAndPortalService;
    private final JwtService jwtService;

    private static final String OFFLINE_MSG = "企业门禁梯控自助申报功能已临时下线维护，请联系园区物业在海康平台处理";

    private static void rejectOffline() {
        throw new BizException(OFFLINE_MSG);
    }

    @Operation(summary = "租户门禁账号登录")
    @PostMapping("/auth/login")
    public Result<Map<String, Object>> login(@RequestBody Map<String, String> body) {
        rejectOffline();
        String username = body == null ? null : body.get("username");
        String password = body == null ? null : body.get("password");
        IotAccessTenantAccount acct = orgAndPortalService.authenticateTenantPortal(username, password);
        String token = jwtService.issueForIdentity("tenant_access", acct.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", token);
        out.put("accountId", acct.getId());
        out.put("username", acct.getUsername());
        out.put("tenantName", acct.getTenantName());
        out.put("orgRefId", acct.getOrgRefId());
        return Result.ok(out);
    }

    @Operation(summary = "获取当前租户账号信息、所属组织与可通行权限摘要")
    @PreAuthorize("hasRole('TENANT_ACCESS')")
    @GetMapping("/access/me")
    public Result<Map<String, Object>> me(Authentication auth) {
        rejectOffline();
        return Result.ok(orgAndPortalService.getTenantPortalProfile(extractAccountId(auth)));
    }

    @Operation(summary = "查询本企业组织员工当前门禁梯控状态")
    @PreAuthorize("hasRole('TENANT_ACCESS')")
    @GetMapping("/access/members")
    public Result<List<Map<String, Object>>> members(Authentication auth) {
        rejectOffline();
        return Result.ok(orgAndPortalService.listTenantPortalMembers(extractAccountId(auth)));
    }

    @Operation(summary = "查询本企业已提交的员工门禁申报审核进度")
    @PreAuthorize("hasRole('TENANT_ACCESS')")
    @GetMapping("/access/requests")
    public Result<List<Map<String, Object>>> requests(Authentication auth) {
        rejectOffline();
        return Result.ok(orgAndPortalService.listTenantPortalRequests(extractAccountId(auth)));
    }

    @Operation(summary = "租户提交新员工录入/失效恢复/离职停权申报（由园区后台确认）")
    @PreAuthorize("hasRole('TENANT_ACCESS')")
    @PostMapping("/access/requests")
    public Result<Map<String, Object>> submitRequest(Authentication auth, @RequestBody TenantEnrollSubmitReq req) {
        rejectOffline();
        return Result.ok(orgAndPortalService.submitTenantEnrollRequest(extractAccountId(auth), req));
    }

    private static Long extractAccountId(Authentication auth) {
        if (auth == null || auth.getName() == null || !auth.getName().startsWith("tenant_access:")) {
            throw new BizException(401, "请使用租户门禁账号登录");
        }
        try {
            return Long.parseLong(auth.getName().substring("tenant_access:".length()));
        } catch (NumberFormatException e) {
            throw new BizException(401, "登录态无效");
        }
    }
}
