package com.zhyq.park.marketing.controller;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.mapper.MktServiceContractMapper;
import com.zhyq.park.marketing.service.MktContractStandardGuardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Tag(name = "全民营销-云仓服务合同标准快照与五道红线闸")
@RestController
@RequestMapping("/crm/marketing/contract")
@RequiredArgsConstructor
public class MktContractStandardController {

    private final MktServiceContractMapper contractMapper;
    private final MktContractStandardGuardService guardService;

    @Operation(summary = "读取合同绑定的价卡/报价双快照与五道红线状态")
    @PreAuthorize("hasAuthority('crm:marketing:contract:query')")
    @GetMapping("/{id}/std-snapshot")
    public Result<Map<String, Object>> getSnapshot(@PathVariable Long id) {
        MktServiceContract c = contractMapper.selectById(id);
        if (c == null) throw new BizException("合同不存在");
        return Result.ok(guardService.getSnapshot(id));
    }

    @Operation(summary = "同步刷新合同草稿的标准核价双快照与红线检测")
    @PreAuthorize("hasAuthority('crm:marketing:contract:edit')")
    @PostMapping("/{id}/sync-snapshot")
    public Result<Map<String, Object>> syncSnapshot(@PathVariable Long id) {
        MktServiceContract c = contractMapper.selectById(id);
        if (c == null) throw new BizException("合同不存在");
        return Result.ok(guardService.syncAndValidateOnDraftOrSubmit(c));
    }

    @Operation(summary = "园区负责人特批放行 STD-03 非标红线（须填写风控对冲措施）")
    @PreAuthorize("hasAuthority('crm:marketing:contract:audit')")
    @PostMapping("/{id}/approve-redlines")
    public Result<Map<String, Object>> approveRedlines(@PathVariable Long id, @RequestBody Map<String, String> body) {
        MktServiceContract c = contractMapper.selectById(id);
        if (c == null) throw new BizException("合同不存在");
        return Result.ok(guardService.approveRedlines(id, body.get("approvalNote")));
    }
}
