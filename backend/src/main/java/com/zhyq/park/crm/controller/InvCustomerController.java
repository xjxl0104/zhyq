package com.zhyq.park.crm.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.entity.Channel;
import com.zhyq.park.crm.entity.InvCustomer;
import com.zhyq.park.crm.mapper.ChannelMapper;
import com.zhyq.park.crm.mapper.InvCustomerMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 招商板块独立客户管理（租仓客户 / 电商客户），与全民营销完全隔离。
 */
@Tag(name = "招商-独立客户管理")
@RestController
@RequestMapping("/crm/inv-customer")
@RequiredArgsConstructor
public class InvCustomerController {

    private final InvCustomerMapper customerMapper;
    private final ChannelMapper channelMapper;

    @Operation(summary = "分页查询招商客户")
    @GetMapping("/page")
    public Result<PageResult<InvCustomer>> page(@RequestParam(defaultValue = "1") int pageNo,
                                                @RequestParam(defaultValue = "10") int pageSize,
                                                @RequestParam(required = false) String bizType,
                                                @RequestParam(required = false) String keyword,
                                                @RequestParam(required = false) Long channelId,
                                                @RequestParam(required = false) String channelCategory,
                                                @RequestParam(required = false) String grade,
                                                @RequestParam(required = false) Integer status,
                                                @RequestParam(required = false) Integer visited,
                                                @RequestParam(required = false) String ownerName) {
        LambdaQueryWrapper<InvCustomer> qw = new LambdaQueryWrapper<>();
        qw.eq(StringUtils.hasText(bizType), InvCustomer::getBizType, bizType)
          .and(StringUtils.hasText(keyword), w -> w.like(InvCustomer::getName, keyword)
                  .or().like(InvCustomer::getBrandName, keyword)
                  .or().like(InvCustomer::getContact, keyword)
                  .or().like(InvCustomer::getPhone, keyword)
                  .or().like(InvCustomer::getCustomerNo, keyword))
          .eq(channelId != null, InvCustomer::getChannelId, channelId)
          .eq(StringUtils.hasText(channelCategory), InvCustomer::getChannelCategory, channelCategory)
          .eq(StringUtils.hasText(grade), InvCustomer::getGrade, grade)
          .eq(status != null, InvCustomer::getStatus, status)
          .eq(visited != null, InvCustomer::getVisited, visited)
          .like(StringUtils.hasText(ownerName), InvCustomer::getOwnerName, ownerName)
          .orderByDesc(InvCustomer::getId);
        IPage<InvCustomer> p = customerMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "招商客户统计")
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats(@RequestParam(required = false) String bizType) {
        LambdaQueryWrapper<InvCustomer> base = new LambdaQueryWrapper<InvCustomer>()
                .eq(StringUtils.hasText(bizType), InvCustomer::getBizType, bizType);
        List<InvCustomer> rows = customerMapper.selectList(base);
        var monthStart = LocalDate.now().withDayOfMonth(1).atStartOfDay();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", rows.size());
        m.put("leaseCount", customerMapper.selectCount(new LambdaQueryWrapper<InvCustomer>().eq(InvCustomer::getBizType, InvCustomer.BIZ_LEASE)));
        m.put("ecommerceCount", customerMapper.selectCount(new LambdaQueryWrapper<InvCustomer>().eq(InvCustomer::getBizType, InvCustomer.BIZ_ECOMMERCE)));
        m.put("channelBrought", rows.stream().filter(r -> r.getChannelId() != null).count());
        m.put("visited", rows.stream().filter(r -> Integer.valueOf(1).equals(r.getVisited())).count());
        m.put("signed", rows.stream().filter(r -> Integer.valueOf(2).equals(r.getStatus())).count());
        m.put("monthNew", rows.stream().filter(r -> r.getCreateTime() != null && !r.getCreateTime().isBefore(monthStart)).count());
        return Result.ok(m);
    }

    @Operation(summary = "客户下拉列表")
    @GetMapping("/list")
    public Result<List<InvCustomer>> list(@RequestParam(required = false) String bizType) {
        return Result.ok(customerMapper.selectList(new LambdaQueryWrapper<InvCustomer>()
                .eq(StringUtils.hasText(bizType), InvCustomer::getBizType, bizType)
                .orderByDesc(InvCustomer::getId)
                .last("LIMIT 300")));
    }

    @Operation(summary = "客户详情")
    @GetMapping("/{id}")
    public Result<InvCustomer> get(@PathVariable Long id) {
        return Result.ok(customerMapper.selectById(id));
    }

    @Operation(summary = "新增招商客户")
    @PostMapping
    public Result<Long> add(@RequestBody InvCustomer body) {
        if (body == null || !StringUtils.hasText(body.getName())) {
            throw new BizException("客户/公司/店铺名称不能为空");
        }
        String biz = InvCustomer.BIZ_ECOMMERCE.equalsIgnoreCase(body.getBizType())
                ? InvCustomer.BIZ_ECOMMERCE : InvCustomer.BIZ_LEASE;
        body.setId(null);
        body.setBizType(biz);
        String prefix = InvCustomer.BIZ_ECOMMERCE.equals(biz) ? "DS-" : "ZK-";
        body.setCustomerNo(prefix + String.format("%04d", customerMapper.maxNoSeq(prefix) + 1));
        if (body.getStatus() == null) body.setStatus(1);
        if (body.getVisited() == null) body.setVisited(0);
        syncChannelSnapshot(body);
        customerMapper.insert(body);
        return Result.ok(body.getId());
    }

    @Operation(summary = "编辑招商客户")
    @PutMapping
    public Result<Void> update(@RequestBody InvCustomer body) {
        if (body == null || body.getId() == null) throw new BizException("缺少客户ID");
        if (!StringUtils.hasText(body.getName())) throw new BizException("客户/公司/店铺名称不能为空");
        body.setCustomerNo(null);
        syncChannelSnapshot(body);
        if (customerMapper.updateById(body) == 0) {
            throw new BizException("客户不存在或已删除");
        }
        return Result.ok();
    }

    @Operation(summary = "删除招商客户")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        customerMapper.deleteById(id);
        return Result.ok();
    }

    public record VisitBody(Integer visited) {}

    @Operation(summary = "一键切换拜访状态")
    @PutMapping("/{id}/visited")
    public Result<Void> markVisited(@PathVariable Long id, @RequestBody VisitBody body) {
        int v = body != null && Integer.valueOf(1).equals(body.visited()) ? 1 : 0;
        if (customerMapper.update(null, new LambdaUpdateWrapper<InvCustomer>()
                .eq(InvCustomer::getId, id)
                .set(InvCustomer::getVisited, v)) == 0) {
            throw new BizException("客户不存在或已删除");
        }
        return Result.ok();
    }

    private void syncChannelSnapshot(InvCustomer body) {
        if (body.getChannelId() != null) {
            Channel ch = channelMapper.selectById(body.getChannelId());
            if (ch != null) {
                body.setChannelName(ch.getName());
                body.setChannelCategory(StringUtils.hasText(ch.getChannelCategory()) ? ch.getChannelCategory() : "中介");
            }
        } else {
            body.setChannelName(null);
            body.setChannelCategory(null);
        }
    }
}
