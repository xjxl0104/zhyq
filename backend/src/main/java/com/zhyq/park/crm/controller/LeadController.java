package com.zhyq.park.crm.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.entity.Channel;
import com.zhyq.park.crm.entity.InvCustomer;
import com.zhyq.park.crm.entity.Lead;
import com.zhyq.park.crm.mapper.ChannelMapper;
import com.zhyq.park.crm.mapper.InvCustomerMapper;
import com.zhyq.park.crm.mapper.LeadMapper;
import com.zhyq.park.crm.service.LeadImportService;
import com.zhyq.park.crm.service.LeadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "招商-线索")
@RestController
@RequestMapping("/crm/lead")
@RequiredArgsConstructor
public class LeadController {

    private final LeadMapper leadMapper;
    private final LeadService leadService;
    private final LeadImportService leadImportService;
    private final InvCustomerMapper invCustomerMapper;
    private final ChannelMapper channelMapper;
    private final ObjectMapper objectMapper;

    @Operation(summary = "分页查询线索")
    @PreAuthorize("hasAuthority('crm:lead:query')")
    @GetMapping("/page")
    public Result<PageResult<Lead>> page(@RequestParam(defaultValue = "1") int pageNo,
                                         @RequestParam(defaultValue = "10") int pageSize,
                                         @RequestParam(required = false) String leadCategory,
                                         @RequestParam(required = false) String contact,
                                         @RequestParam(required = false) String phone,
                                         @RequestParam(required = false) String company,
                                         @RequestParam(required = false) Integer status,
                                         @RequestParam(required = false) String stageGroup,
                                         @RequestParam(required = false) String source,
                                         @RequestParam(required = false) String leadNo,
                                         @RequestParam(required = false) String grade,
                                         @RequestParam(required = false) String customerType,
                                         @RequestParam(required = false) String ownerName,
                                         @RequestParam(required = false) Long channelId,
                                         @RequestParam(required = false) Long invCustomerId,
                                         @RequestParam(required = false) Integer visited) {
        LambdaQueryWrapper<Lead> qw = new LambdaQueryWrapper<>();
        qw.eq(StringUtils.hasText(leadCategory), Lead::getLeadCategory, leadCategory)
          .like(StringUtils.hasText(contact), Lead::getContact, contact)
          .like(StringUtils.hasText(phone), Lead::getPhone, phone)
          .like(StringUtils.hasText(company), Lead::getCompany, company)
          .eq(status != null, Lead::getStatus, status)
          .eq(StringUtils.hasText(source), Lead::getSource, source)
          .like(StringUtils.hasText(leadNo), Lead::getLeadNo, leadNo)
          .eq(StringUtils.hasText(grade), Lead::getGrade, grade)
          .eq(StringUtils.hasText(customerType), Lead::getCustomerType, customerType)
          .like(StringUtils.hasText(ownerName), Lead::getOwnerName, ownerName)
          .eq(channelId != null, Lead::getChannelId, channelId)
          .eq(invCustomerId != null, Lead::getInvCustomerId, invCustomerId)
          .eq(visited != null, Lead::getVisited, visited);
        if (status == null && StringUtils.hasText(stageGroup)) {
            if ("COMPLETED".equalsIgnoreCase(stageGroup.trim())) {
                qw.in(Lead::getStatus, LeadService.ST_SIGNED, LeadService.ST_MOVED_IN);
            } else if ("FOLLOWING".equalsIgnoreCase(stageGroup.trim())) {
                qw.in(Lead::getStatus, LeadService.ST_PENDING, LeadService.ST_FOLLOWING,
                        LeadService.ST_VISITED, LeadService.ST_QUOTED);
            }
        }
        qw.orderByDesc(Lead::getId);
        IPage<Lead> p = leadMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "线索统计")
    @PreAuthorize("hasAuthority('crm:lead:query')")
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats(@RequestParam(required = false) String leadCategory) {
        List<Lead> all = leadMapper.selectList(new LambdaQueryWrapper<Lead>()
                .eq(StringUtils.hasText(leadCategory), Lead::getLeadCategory, leadCategory));
        LocalDate today = LocalDate.now();
        LocalDateTime monthStart = today.withDayOfMonth(1).atStartOfDay();

        long total = all.size();
        long todayNew = all.stream()
                .filter(l -> l.getCreateTime() != null && l.getCreateTime().toLocalDate().isEqual(today))
                .count();
        long monthNew = all.stream()
                .filter(l -> l.getCreateTime() != null && !l.getCreateTime().isBefore(monthStart))
                .count();
        long invalid = all.stream()
                .filter(l -> Integer.valueOf(LeadService.ST_LOST).equals(l.getStatus()))
                .count();
        long monthConverted = all.stream()
                .filter(l -> l.getCreateTime() != null && !l.getCreateTime().isBefore(monthStart))
                .filter(l -> Integer.valueOf(LeadService.ST_SIGNED).equals(l.getStatus())
                        || Integer.valueOf(LeadService.ST_MOVED_IN).equals(l.getStatus()))
                .count();
        BigDecimal convertRate = monthNew == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(monthConverted * 100.0 / monthNew).setScale(1, RoundingMode.HALF_UP);

        long followingCount = all.stream()
                .filter(l -> l.getStatus() == null
                        || Integer.valueOf(LeadService.ST_PENDING).equals(l.getStatus())
                        || Integer.valueOf(LeadService.ST_FOLLOWING).equals(l.getStatus())
                        || Integer.valueOf(LeadService.ST_VISITED).equals(l.getStatus())
                        || Integer.valueOf(LeadService.ST_QUOTED).equals(l.getStatus()))
                .count();
        long completedCount = all.stream()
                .filter(l -> Integer.valueOf(LeadService.ST_SIGNED).equals(l.getStatus())
                        || Integer.valueOf(LeadService.ST_MOVED_IN).equals(l.getStatus()))
                .count();

        Map<String, Object> map = new HashMap<>();
        map.put("total", total);
        map.put("todayNew", todayNew);
        map.put("monthNew", monthNew);
        map.put("invalid", invalid);
        map.put("convertRate", convertRate);
        map.put("followingCount", followingCount);
        map.put("completedCount", completedCount);
        return Result.ok(map);
    }

    @Operation(summary = "线索详情")
    @PreAuthorize("hasAuthority('crm:lead:query')")
    @GetMapping("/{id}")
    public Result<Lead> get(@PathVariable Long id) {
        return Result.ok(leadMapper.selectById(id));
    }

    @Operation(summary = "新增线索(自动发客户编号 KH-xxxx)")
    @PreAuthorize("hasAuthority('crm:lead:add')")
    @PostMapping
    public Result<Long> add(@RequestBody Lead lead) {
        return Result.ok(leadService.create(lead));
    }

    @Operation(summary = "修改线索(白名单字段,编号与跟进统计不可改)")
    @PreAuthorize("hasAuthority('crm:lead:edit')")
    @PutMapping
    public Result<Void> update(@RequestBody Lead lead) {
        leadService.update(lead);
        return Result.ok();
    }

    @Operation(summary = "删除线索")
    @PreAuthorize("hasAuthority('crm:lead:delete')")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        leadMapper.deleteById(id);
        return Result.ok();
    }

    /**
     * 导入《云仓产业园客户信息收集与回访登记表》的「客户信息登记表」页。
     * 按表头文字认列,不依赖列顺序;同姓名+电话已存在则跳过,重复导入同一份文件不会翻倍。
     */
    @Operation(summary = "导入客户信息登记表(xlsx/xls)")
    @PreAuthorize("hasAuthority('crm:lead:import')")
    @PostMapping("/import")
    public Result<LeadImportService.ImportResult> importExcel(@RequestParam("file") MultipartFile file) {
        return Result.ok(leadImportService.importWorkbook(file));
    }

    public record StageRequest(Integer status, Integer stagePercent, Integer visited) {}

    @Operation(summary = "动态调整商机阶段与完成比例/拜访状态")
    @PreAuthorize("hasAuthority('crm:lead:edit')")
    @PostMapping("/{id}/stage")
    public Result<Void> updateStage(@PathVariable Long id, @RequestBody StageRequest req) {
        if (req == null) return Result.ok();
        leadService.updateStage(id, req.status(), req.stagePercent(), req.visited());
        return Result.ok();
    }

    @Operation(summary = "转客户(线索转化,置为已签约并自动同步到独立招商客户管理)")
    @PreAuthorize("hasAuthority('crm:lead:edit')")
    @Transactional(rollbackFor = Exception.class)
    @PostMapping("/{id}/convert")
    public Result<Long> convert(@PathVariable Long id) {
        leadService.updateStage(id, LeadService.ST_SIGNED, 90, null);
        Lead lead = leadMapper.selectById(id);
        if (lead == null) return Result.ok(null);
        if (lead.getInvCustomerId() != null) {
            return Result.ok(lead.getInvCustomerId());
        }
        boolean isShipping = "SHIPPING".equalsIgnoreCase(lead.getLeadCategory());
        String biz = isShipping ? InvCustomer.BIZ_ECOMMERCE : InvCustomer.BIZ_LEASE;
        String prefix = isShipping ? "DS-" : "ZK-";
        InvCustomer cust = new InvCustomer();
        cust.setBizType(biz);
        cust.setCustomerNo(prefix + String.format("%04d", invCustomerMapper.maxNoSeq(prefix) + 1));
        cust.setName(StringUtils.hasText(lead.getCompany()) ? lead.getCompany().trim() : lead.getContact().trim());
        cust.setContact(lead.getContact());
        cust.setPhone(lead.getPhone());
        cust.setIndustry(lead.getGoodsType());
        cust.setSource(lead.getSource());
        cust.setChannelId(lead.getChannelId());
        cust.setChannelName(lead.getChannelName());
        if (lead.getChannelId() != null) {
            Channel ch = channelMapper.selectById(lead.getChannelId());
            if (ch != null) {
                cust.setChannelName(ch.getName());
                cust.setChannelCategory(StringUtils.hasText(ch.getChannelCategory()) ? ch.getChannelCategory() : "中介");
            }
        }
        cust.setDemandArea(lead.getDemandArea());
        cust.setCoopMode(lead.getCoopMode());
        cust.setBudgetPrice(lead.getBudgetPrice());
        cust.setCoopPeriod(lead.getCoopPeriod());
        cust.setIntentPark(lead.getIntentPark());
        cust.setDailyOrders(lead.getOrderVolume());
        cust.setRegion(lead.getRegion());
        cust.setAddress(lead.getAddress());
        cust.setLng(lead.getLng());
        cust.setLat(lead.getLat());
        cust.setVisited(lead.getVisited() != null ? lead.getVisited() : 0);
        cust.setGrade(lead.getGrade());
        cust.setOwnerName(lead.getOwnerName());
        cust.setStatus(2); // 已签约
        cust.setRemark(lead.getRemark());
        if (StringUtils.hasText(lead.getEcommerceJson())) {
            try {
                JsonNode n = objectMapper.readTree(lead.getEcommerceJson());
                cust.setSalesPlatforms(textOrNull(n, "salesPlatforms"));
                cust.setProductCategories(textOrNull(n, "productCategories"));
                cust.setProductWeights(textOrNull(n, "productWeights"));
                cust.setSkuCount(textOrNull(n, "skuCount"));
                cust.setItemsPerParcel(textOrNull(n, "itemsPerParcel"));
                cust.setWarehouseMode(textOrNull(n, "warehouseMode"));
                cust.setCouriers(textOrNull(n, "couriers"));
                cust.setPainPoints(textOrNull(n, "painPoints"));
            } catch (Exception ignored) { /* malformed json does not block conversion */ }
        }
        invCustomerMapper.insert(cust);
        leadMapper.update(null, new LambdaUpdateWrapper<Lead>()
                .eq(Lead::getId, id)
                .set(Lead::getInvCustomerId, cust.getId()));
        return Result.ok(cust.getId());
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return null;
        String s = node.get(field).asText("").trim();
        return s.isEmpty() ? null : s;
    }
}
