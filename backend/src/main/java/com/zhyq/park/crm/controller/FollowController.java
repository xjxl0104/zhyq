package com.zhyq.park.crm.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.entity.Follow;
import com.zhyq.park.crm.entity.Lead;
import com.zhyq.park.crm.mapper.FollowMapper;
import com.zhyq.park.crm.mapper.LeadMapper;
import com.zhyq.park.crm.service.FollowService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "招商-跟进记录")
@RestController
@RequestMapping("/crm/follow")
@RequiredArgsConstructor
public class FollowController {

    private final FollowMapper followMapper;
    private final FollowService followService;
    private final LeadMapper leadMapper;

    @Operation(summary = "查询线索或招商客户的跟进记录(按跟进日期倒序)")
    @PreAuthorize("hasAuthority('crm:follow:query')")
    @GetMapping("/list")
    public Result<List<Follow>> list(@RequestParam(required = false) Long leadId,
                                     @RequestParam(required = false) Long invCustomerId) {
        if (leadId == null && invCustomerId == null) {
            return Result.ok(List.of());
        }
        LambdaQueryWrapper<Follow> qw = new LambdaQueryWrapper<>();
        if (leadId != null) {
            qw.eq(Follow::getLeadId, leadId);
        } else {
            List<Long> relatedLeadIds = leadMapper.selectList(
                    new LambdaQueryWrapper<Lead>().eq(Lead::getInvCustomerId, invCustomerId))
                    .stream().map(Lead::getId).toList();
            if (relatedLeadIds.isEmpty()) {
                qw.eq(Follow::getInvCustomerId, invCustomerId);
            } else {
                qw.and(w -> w.eq(Follow::getInvCustomerId, invCustomerId)
                        .or().in(Follow::getLeadId, relatedLeadIds));
            }
        }
        qw.orderByDesc(Follow::getFollowDate).orderByDesc(Follow::getId);
        return Result.ok(followMapper.selectList(qw));
    }

    @Operation(summary = "新增跟进记录(自动发编号并同步回写线索/客户跟进统计)")
    @PreAuthorize("hasAuthority('crm:follow:add')")
    @PostMapping
    public Result<Long> add(@RequestBody Follow follow) {
        return Result.ok(followService.add(follow));
    }
}
