package com.zhyq.park.crm.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.entity.Channel;
import com.zhyq.park.crm.entity.InvCustomer;
import com.zhyq.park.crm.entity.Lead;
import com.zhyq.park.crm.mapper.ChannelMapper;
import com.zhyq.park.crm.mapper.InvCustomerMapper;
import com.zhyq.park.crm.mapper.LeadMapper;
import com.zhyq.park.crm.service.LeadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 招商板块独立客户管理（租仓客户 / 电商客户），与全民营销完全隔离。
 * 业务闭环：渠道管理（获取客户） -> 客户管理（日常维护与跟进） -> 线索管理（需求明晰后立项重点跟进）。
 */
@Tag(name = "招商-独立客户管理")
@RestController
@RequestMapping("/crm/inv-customer")
@RequiredArgsConstructor
public class InvCustomerController {

    private final InvCustomerMapper customerMapper;
    private final ChannelMapper channelMapper;
    private final LeadMapper leadMapper;
    private final LeadService leadService;
    private final ObjectMapper objectMapper;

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
        List<InvCustomer> records = p.getRecords();
        if (records != null && !records.isEmpty()) {
            List<Long> ids = records.stream().map(InvCustomer::getId).filter(Objects::nonNull).toList();
            if (!ids.isEmpty()) {
                List<Lead> leads = leadMapper.selectList(new LambdaQueryWrapper<Lead>()
                        .in(Lead::getInvCustomerId, ids)
                        .ne(Lead::getStatus, LeadService.ST_LOST));
                Map<Long, Integer> cntMap = new HashMap<>();
                for (Lead l : leads) {
                    if (l.getInvCustomerId() != null) {
                        cntMap.merge(l.getInvCustomerId(), 1, Integer::sum);
                    }
                }
                for (InvCustomer c : records) {
                    c.setActiveLeadCount(cntMap.getOrDefault(c.getId(), 0));
                }
            }
        }
        return Result.ok(PageResult.of(p.getTotal(), records));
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

    public record CreateLeadBody(
            String leadCategory,
            String demandArea,
            String coopMode,
            String budgetPrice,
            String coopPeriod,
            String intentPark,
            String goodsType,
            String orderVolume,
            String grade,
            String ownerName,
            Integer status,
            LocalDateTime nextFollow,
            String remark,
            String ecommerceJson
    ) {}

    @Operation(summary = "从客户管理明确需求并立项为重点线索（客户 -> 线索）")
    @Transactional(rollbackFor = Exception.class)
    @PostMapping("/{id}/create-lead")
    public Result<Map<String, Object>> createLeadFromCustomer(@PathVariable Long id,
                                                              @RequestBody(required = false) CreateLeadBody req) {
        InvCustomer cust = customerMapper.selectById(id);
        if (cust == null) {
            throw new BizException("客户不存在或已删除");
        }
        boolean defaultShipping = InvCustomer.BIZ_ECOMMERCE.equalsIgnoreCase(cust.getBizType());
        String cat = (req != null && StringUtils.hasText(req.leadCategory()))
                ? req.leadCategory().trim().toUpperCase(Locale.ROOT)
                : (defaultShipping ? "SHIPPING" : "LEASE");

        Lead lead = new Lead();
        lead.setInvCustomerId(cust.getId());
        lead.setLeadCategory("SHIPPING".equals(cat) ? "SHIPPING" : "LEASE");
        lead.setRegisterDate(LocalDate.now());
        lead.setSource(StringUtils.hasText(cust.getSource()) ? cust.getSource()
                : (cust.getChannelId() != null ? "渠道引荐" : "客户管理明确线索"));
        lead.setContact(StringUtils.hasText(cust.getContact()) ? cust.getContact() : cust.getName());
        lead.setPhone(cust.getPhone());
        lead.setCompany(cust.getName());
        lead.setCustomerType(defaultShipping ? "电商/云仓发货客户" : "租仓客户");
        lead.setChannelId(cust.getChannelId());
        lead.setChannelName(cust.getChannelName());
        lead.setDemandArea(firstText(req != null ? req.demandArea() : null, cust.getDemandArea()));
        lead.setCoopMode(firstText(req != null ? req.coopMode() : null, cust.getCoopMode()));
        lead.setBudgetPrice(firstText(req != null ? req.budgetPrice() : null, cust.getBudgetPrice()));
        lead.setCoopPeriod(firstText(req != null ? req.coopPeriod() : null, cust.getCoopPeriod()));
        lead.setIntentPark(firstText(req != null ? req.intentPark() : null, cust.getIntentPark()));
        lead.setGoodsType(firstText(req != null ? req.goodsType() : null, firstText(cust.getProductCategories(), cust.getIndustry())));
        lead.setOrderVolume(firstText(req != null ? req.orderVolume() : null, cust.getDailyOrders()));
        lead.setRegion(cust.getRegion());
        lead.setAddress(cust.getAddress());
        lead.setLng(cust.getLng());
        lead.setLat(cust.getLat());
        lead.setVisited(cust.getVisited() != null ? cust.getVisited() : 0);
        lead.setGrade(firstText(req != null ? req.grade() : null, cust.getGrade()));
        lead.setOwnerName(firstText(req != null ? req.ownerName() : null, cust.getOwnerName()));
        lead.setStatus(req != null && req.status() != null ? req.status() : LeadService.ST_FOLLOWING);
        lead.setStagePercent(LeadService.defaultStagePercent(lead.getStatus()));
        lead.setNextFollow(req != null ? req.nextFollow() : cust.getNextFollow());
        lead.setRemark(firstText(req != null ? req.remark() : null, cust.getRemark()));
        if (req != null && StringUtils.hasText(req.ecommerceJson())) {
            lead.setEcommerceJson(req.ecommerceJson());
        } else if ("SHIPPING".equals(lead.getLeadCategory())) {
            lead.setEcommerceJson(buildEcomJsonFromCustomer(cust));
        }

        Long leadId = leadService.create(lead);
        Lead created = leadMapper.selectById(leadId);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("id", leadId);
        resp.put("leadNo", created != null ? created.getLeadNo() : "");
        resp.put("leadCategory", lead.getLeadCategory());
        return Result.ok(resp);
    }

    private String buildEcomJsonFromCustomer(InvCustomer c) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (StringUtils.hasText(c.getSalesPlatforms())) m.put("salesPlatforms", c.getSalesPlatforms());
        if (StringUtils.hasText(c.getProductCategories())) m.put("productCategories", c.getProductCategories());
        if (StringUtils.hasText(c.getProductWeights())) m.put("productWeights", c.getProductWeights());
        if (StringUtils.hasText(c.getSkuCount())) m.put("skuCount", c.getSkuCount());
        if (StringUtils.hasText(c.getItemsPerParcel())) m.put("itemsPerParcel", c.getItemsPerParcel());
        if (StringUtils.hasText(c.getWarehouseMode())) m.put("warehouseMode", c.getWarehouseMode());
        if (StringUtils.hasText(c.getCouriers())) m.put("couriers", c.getCouriers());
        if (StringUtils.hasText(c.getPainPoints())) m.put("painPoints", c.getPainPoints());
        if (m.isEmpty()) return null;
        try {
            return objectMapper.writeValueAsString(m);
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstText(String a, String b) {
        if (StringUtils.hasText(a)) return a.trim();
        return StringUtils.hasText(b) ? b.trim() : null;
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
