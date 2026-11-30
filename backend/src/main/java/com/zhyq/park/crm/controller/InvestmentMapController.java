package com.zhyq.park.crm.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.entity.Channel;
import com.zhyq.park.crm.entity.InvCustomer;
import com.zhyq.park.crm.entity.Lead;
import com.zhyq.park.crm.entity.MapPark;
import com.zhyq.park.crm.mapper.ChannelMapper;
import com.zhyq.park.crm.mapper.InvCustomerMapper;
import com.zhyq.park.crm.mapper.LeadMapper;
import com.zhyq.park.crm.mapper.MapParkMapper;
import com.zhyq.park.crm.service.LeadService;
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
 * 招商地图：
 * 1) 租仓业务地图：覆盖全广州市产业园考察点位（建筑/运营/使用性质/租金信息）；
 * 2) 发货线索地图：标注发货线索/电商客户位置（客户名称、行业/品类、日单量、是否已拜访）；
 * 3) 同时聚合渠道人员与租仓客户已定位点位，严格独立于全民营销。
 */
@Tag(name = "招商-招商地图")
@RestController
@RequestMapping("/crm/map")
@RequiredArgsConstructor
public class InvestmentMapController {

    private final MapParkMapper mapParkMapper;
    private final LeadMapper leadMapper;
    private final InvCustomerMapper invCustomerMapper;
    private final ChannelMapper channelMapper;
    private final LeadService leadService;

    @Operation(summary = "招商地图全量点位聚合")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview(@RequestParam(required = false) String district,
                                                @RequestParam(required = false) String keyword) {
        LambdaQueryWrapper<MapPark> pq = new LambdaQueryWrapper<MapPark>()
                .eq(StringUtils.hasText(district), MapPark::getDistrict, district)
                .and(StringUtils.hasText(keyword), w -> w.like(MapPark::getParkName, keyword)
                        .or().like(MapPark::getAddress, keyword)
                        .or().like(MapPark::getUsageNature, keyword)
                        .or().like(MapPark::getOperatorName, keyword))
                .orderByDesc(MapPark::getId);
        List<MapPark> parks = mapParkMapper.selectList(pq);

        List<Lead> leadsWithGeo = leadMapper.selectList(new LambdaQueryWrapper<Lead>()
                .isNotNull(Lead::getLng).isNotNull(Lead::getLat)
                .and(StringUtils.hasText(district), w -> w.like(Lead::getRegion, district).or().like(Lead::getAddress, district))
                .and(StringUtils.hasText(keyword), w -> w.like(Lead::getCompany, keyword)
                        .or().like(Lead::getContact, keyword)
                        .or().like(Lead::getGoodsType, keyword)
                        .or().like(Lead::getAddress, keyword))
                .orderByDesc(Lead::getId));

        List<Lead> shippingLeads = leadsWithGeo.stream()
                .filter(l -> "SHIPPING".equalsIgnoreCase(l.getLeadCategory())).toList();
        List<Lead> leaseLeads = leadsWithGeo.stream()
                .filter(l -> !"SHIPPING".equalsIgnoreCase(l.getLeadCategory())).toList();

        List<InvCustomer> customers = invCustomerMapper.selectList(new LambdaQueryWrapper<InvCustomer>()
                .isNotNull(InvCustomer::getLng).isNotNull(InvCustomer::getLat)
                .and(StringUtils.hasText(district), w -> w.like(InvCustomer::getRegion, district).or().like(InvCustomer::getAddress, district))
                .and(StringUtils.hasText(keyword), w -> w.like(InvCustomer::getName, keyword)
                        .or().like(InvCustomer::getBrandName, keyword)
                        .or().like(InvCustomer::getIndustry, keyword)
                        .or().like(InvCustomer::getAddress, keyword))
                .orderByDesc(InvCustomer::getId));

        List<Channel> channels = channelMapper.selectList(new LambdaQueryWrapper<Channel>()
                .isNotNull(Channel::getLng).isNotNull(Channel::getLat)
                .and(StringUtils.hasText(district), w -> w.like(Channel::getRegion, district).or().like(Channel::getAddress, district))
                .and(StringUtils.hasText(keyword), w -> w.like(Channel::getName, keyword)
                        .or().like(Channel::getContact, keyword)
                        .or().like(Channel::getAddress, keyword))
                .orderByDesc(Channel::getId));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("parks", parks);
        out.put("shippingLeads", shippingLeads);
        out.put("leaseLeads", leaseLeads);
        out.put("customers", customers);
        out.put("channels", channels);
        return Result.ok(out);
    }

    @Operation(summary = "查询产业园考察列表")
    @GetMapping("/parks")
    public Result<List<MapPark>> listParks(@RequestParam(required = false) String district,
                                           @RequestParam(required = false) String usageNature,
                                           @RequestParam(required = false) Integer visitStatus,
                                           @RequestParam(required = false) String keyword) {
        return Result.ok(mapParkMapper.selectList(new LambdaQueryWrapper<MapPark>()
                .eq(StringUtils.hasText(district), MapPark::getDistrict, district)
                .eq(StringUtils.hasText(usageNature), MapPark::getUsageNature, usageNature)
                .eq(visitStatus != null, MapPark::getVisitStatus, visitStatus)
                .and(StringUtils.hasText(keyword), w -> w.like(MapPark::getParkName, keyword)
                        .or().like(MapPark::getAddress, keyword)
                        .or().like(MapPark::getOperatorName, keyword))
                .orderByDesc(MapPark::getId)));
    }

    @Operation(summary = "新增产业园考察点位")
    @PostMapping("/parks")
    public Result<Long> addPark(@RequestBody MapPark park) {
        if (park == null || !StringUtils.hasText(park.getParkName())) {
            throw new BizException("请填写产业园/仓库名称");
        }
        if (park.getLng() == null || park.getLat() == null) {
            throw new BizException("请在地图上定位该产业园坐标");
        }
        park.setId(null);
        if (park.getVisitStatus() == null) park.setVisitStatus(1);
        if (park.getVisitDate() == null && Integer.valueOf(1).equals(park.getVisitStatus())) {
            park.setVisitDate(LocalDate.now());
        }
        mapParkMapper.insert(park);
        return Result.ok(park.getId());
    }

    @Operation(summary = "更新产业园考察点位")
    @PutMapping("/parks")
    public Result<Void> updatePark(@RequestBody MapPark park) {
        if (park == null || park.getId() == null) throw new BizException("缺少点位ID");
        if (!StringUtils.hasText(park.getParkName())) throw new BizException("请填写产业园/仓库名称");
        if (mapParkMapper.updateById(park) == 0) {
            throw new BizException("产业园点位不存在或已删除");
        }
        return Result.ok();
    }

    @Operation(summary = "删除产业园考察点位")
    @DeleteMapping("/parks/{id}")
    public Result<Void> deletePark(@PathVariable Long id) {
        mapParkMapper.deleteById(id);
        return Result.ok();
    }

    public record VisitToggle(Integer visited) {}

    @Operation(summary = "地图上快速标记线索是否已拜访")
    @PutMapping("/lead/{id}/visited")
    public Result<Void> markLeadVisited(@PathVariable Long id, @RequestBody VisitToggle req) {
        leadService.updateStage(id, null, null, req != null && Integer.valueOf(1).equals(req.visited()) ? 1 : 0);
        return Result.ok();
    }

    @Operation(summary = "地图上快速标记招商客户是否已拜访")
    @PutMapping("/customer/{id}/visited")
    public Result<Void> markCustomerVisited(@PathVariable Long id, @RequestBody VisitToggle req) {
        int v = req != null && Integer.valueOf(1).equals(req.visited()) ? 1 : 0;
        if (invCustomerMapper.update(null, new LambdaUpdateWrapper<InvCustomer>()
                .eq(InvCustomer::getId, id)
                .set(InvCustomer::getVisited, v)) == 0) {
            throw new BizException("客户不存在或已删除");
        }
        return Result.ok();
    }
}
