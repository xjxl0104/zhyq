package com.zhyq.park.system.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.system.dto.JibaoAccountRequest;
import com.zhyq.park.system.dto.JibaoAccountView;
import com.zhyq.park.system.service.JibaoAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "系统管理-集包账号")
@RestController
@RequestMapping("/ops/jibao-account")
@RequiredArgsConstructor
@PreAuthorize("hasRole('admin') or hasAuthority('ops:jibao-account:manage')")
public class JibaoAccountController {

    private final JibaoAccountService jibaoAccountService;

    @Operation(summary = "仅集包管理权限的账号列表")
    @GetMapping
    public Result<List<JibaoAccountView>> list() {
        return Result.ok(jibaoAccountService.list());
    }

    @Operation(summary = "新建集包账号（权限固定为集包管理）")
    @PostMapping
    public Result<Long> create(@RequestBody JibaoAccountRequest request) {
        return Result.ok(jibaoAccountService.create(request));
    }

    @Operation(summary = "编辑集包账号：资料、密码、启停")
    @PutMapping
    public Result<Void> update(@RequestBody JibaoAccountRequest request) {
        jibaoAccountService.update(request);
        return Result.ok();
    }
}
