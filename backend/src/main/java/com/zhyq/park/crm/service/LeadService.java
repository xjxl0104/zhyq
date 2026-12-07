package com.zhyq.park.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.crm.entity.InvCustomer;
import com.zhyq.park.crm.entity.Lead;
import com.zhyq.park.crm.mapper.InvCustomerMapper;
import com.zhyq.park.crm.mapper.LeadMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 线索服务:客户编号生成 + 白名单更新。
 *
 * <p>编号 KH-0001 按库中最大号递增,不用随机数 —— 登记表是人工按顺序看的,跳号会让人以为丢了记录。
 * 唯一键 uk_lead_no 兜底并发。</p>
 *
 * <p>update 走白名单:编号、跟进统计(lastFollowDate/followCount)、审计字段一律不接受入参,
 * 前者是服务端发号,后者由跟进记录回写。口径对齐 PurPlanController.update。</p>
 */
@Service
@RequiredArgsConstructor
public class LeadService {

    /** 状态:商机全阶段 */
    public static final int ST_PENDING = 1;   // 电话咨询/待跟进 (15%)
    public static final int ST_FOLLOWING = 2; // 跟进中/需求确认 (30%)
    public static final int ST_VISITED = 3;   // 已约看仓/已对接 (50%)
    public static final int ST_QUOTED = 4;    // 已报价/洽谈中 (70%)
    public static final int ST_SIGNED = 5;    // 已签约/已成交 (90%)
    public static final int ST_LOST = 6;      // 已流失/暂缓 (0%)
    public static final int ST_MOVED_IN = 7;  // 已入驻/已发货 (100%)

    public static int defaultStagePercent(Integer status) {
        if (status == null) return 15;
        return switch (status) {
            case ST_PENDING -> 15;
            case ST_FOLLOWING -> 30;
            case ST_VISITED -> 50;
            case ST_QUOTED -> 70;
            case ST_SIGNED -> 90;
            case ST_MOVED_IN -> 100;
            case ST_LOST -> 0;
            default -> 15;
        };
    }

    private static final String NO_PREFIX = "KH-";

    private final LeadMapper leadMapper;
    private final com.zhyq.park.marketing.mapper.MktPromoterMapper promoterMapper;
    @Autowired(required = false)
    private InvCustomerMapper invCustomerMapper;

    @Transactional(rollbackFor = Exception.class)
    public Long create(Lead lead) {
        if (lead.getReferrerId() != null) {
            var promoter = promoterMapper.selectForUpdate(lead.getReferrerId());
            if (promoter == null || !Integer.valueOf(1).equals(promoter.getStatus()))
                throw new BizException("推荐伙伴不存在或状态异常");
        }
        // 若关联了招商客户档案，自动补齐基础客户信息与渠道溯源
        if (lead.getInvCustomerId() != null && invCustomerMapper != null) {
            InvCustomer cust = invCustomerMapper.selectById(lead.getInvCustomerId());
            if (cust != null) {
                if (!StringUtils.hasText(lead.getCompany())) lead.setCompany(cust.getName());
                if (!StringUtils.hasText(lead.getContact())) lead.setContact(StringUtils.hasText(cust.getContact()) ? cust.getContact() : cust.getName());
                if (!StringUtils.hasText(lead.getPhone())) lead.setPhone(cust.getPhone());
                if (!StringUtils.hasText(lead.getSource())) lead.setSource(cust.getSource());
                if (lead.getChannelId() == null) lead.setChannelId(cust.getChannelId());
                if (!StringUtils.hasText(lead.getChannelName())) lead.setChannelName(cust.getChannelName());
                if (!StringUtils.hasText(lead.getRegion())) lead.setRegion(cust.getRegion());
                if (!StringUtils.hasText(lead.getAddress())) lead.setAddress(cust.getAddress());
                if (lead.getLng() == null) lead.setLng(cust.getLng());
                if (lead.getLat() == null) lead.setLat(cust.getLat());
                if (!StringUtils.hasText(lead.getOwnerName())) lead.setOwnerName(cust.getOwnerName());
            }
        }
        lead.setId(null);
        lead.setLeadNo(nextLeadNo());
        // 跟进统计归服务端,由跟进记录回写
        lead.setFollowCount(0);
        lead.setLastFollowDate(null);
        if (lead.getStatus() == null) {
            lead.setStatus(ST_PENDING);
        }
        if (lead.getLeadCategory() == null || lead.getLeadCategory().isBlank()) {
            lead.setLeadCategory("LEASE");
        }
        if (lead.getStagePercent() == null) {
            lead.setStagePercent(defaultStagePercent(lead.getStatus()));
        }
        if (lead.getVisited() == null) {
            lead.setVisited(0);
        }
        validate(lead);
        leadMapper.insert(lead);
        return lead.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(Lead lead) {
        if (lead.getId() == null) {
            throw new BizException("缺少线索ID");
        }
        validate(lead);
        int pct = lead.getStagePercent() != null ? Math.max(0, Math.min(100, lead.getStagePercent()))
                : defaultStagePercent(lead.getStatus());
        int updated = leadMapper.update(null, new LambdaUpdateWrapper<Lead>()
                .eq(Lead::getId, lead.getId())
                .set(Lead::getLeadCategory, lead.getLeadCategory() == null || lead.getLeadCategory().isBlank() ? "LEASE" : lead.getLeadCategory())
                .set(Lead::getRegisterDate, lead.getRegisterDate())
                .set(Lead::getSource, lead.getSource())
                .set(Lead::getContact, lead.getContact())
                .set(Lead::getPhone, lead.getPhone())
                .set(Lead::getCompany, lead.getCompany())
                .set(Lead::getCustomerType, lead.getCustomerType())
                .set(Lead::getCoopMode, lead.getCoopMode())
                .set(Lead::getDemandArea, lead.getDemandArea())
                .set(Lead::getGoodsType, lead.getGoodsType())
                .set(Lead::getOrderVolume, lead.getOrderVolume())
                .set(Lead::getCoopPeriod, lead.getCoopPeriod())
                .set(Lead::getBudgetPrice, lead.getBudgetPrice())
                .set(Lead::getIntentPark, lead.getIntentPark())
                .set(Lead::getRegion, lead.getRegion())
                .set(Lead::getAddress, lead.getAddress())
                .set(Lead::getLng, lead.getLng())
                .set(Lead::getLat, lead.getLat())
                .set(Lead::getGrade, lead.getGrade())
                .set(Lead::getOwnerName, lead.getOwnerName())
                .set(Lead::getStatus, lead.getStatus())
                .set(Lead::getStagePercent, pct)
                .set(Lead::getVisited, lead.getVisited() == null ? 0 : lead.getVisited())
                .set(Lead::getChannelId, lead.getChannelId())
                .set(Lead::getChannelName, lead.getChannelName())
                .set(Lead::getInvCustomerId, lead.getInvCustomerId())
                .set(Lead::getNextFollow, lead.getNextFollow())
                .set(Lead::getRemark, lead.getRemark())
                .set(Lead::getEcommerceJson, lead.getEcommerceJson()));
        if (updated == 0) {
            throw new BizException("线索不存在或已删除");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateStage(Long id, Integer status, Integer stagePercent, Integer visited) {
        if (id == null) throw new BizException("缺少线索ID");
        if (status != null && (status < ST_PENDING || status > ST_MOVED_IN)) {
            throw new BizException("线索状态不合法");
        }
        LambdaUpdateWrapper<Lead> uw = new LambdaUpdateWrapper<Lead>().eq(Lead::getId, id);
        if (status != null) {
            uw.set(Lead::getStatus, status);
            uw.set(Lead::getStagePercent, stagePercent != null
                    ? Math.max(0, Math.min(100, stagePercent))
                    : defaultStagePercent(status));
        } else if (stagePercent != null) {
            uw.set(Lead::getStagePercent, Math.max(0, Math.min(100, stagePercent)));
        }
        if (visited != null) {
            uw.set(Lead::getVisited, visited == 1 ? 1 : 0);
        }
        if (leadMapper.update(null, uw) == 0) {
            throw new BizException("线索不存在或已删除");
        }
    }

    /** 下一个客户编号:KH- + 4 位顺序号,库中最大号 +1(含已删除的行,避免重发撞唯一键)。 */
    String nextLeadNo() {
        return NO_PREFIX + String.format("%04d", leadMapper.maxNoSeq(NO_PREFIX) + 1);
    }

    /** 从 KH-0007 取出 7;取不出按 0 计,让新号从 0001 开始。 */
    static int parseSeq(String leadNo) {
        if (leadNo == null || !leadNo.startsWith(NO_PREFIX)) {
            return 0;
        }
        try {
            return Integer.parseInt(leadNo.substring(NO_PREFIX.length()).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void validate(Lead lead) {
        if (lead.getContact() == null || lead.getContact().isBlank()) {
            throw new BizException("客户姓名不能为空");
        }
        Integer st = lead.getStatus();
        if (st != null && (st < ST_PENDING || st > ST_MOVED_IN)) {
            throw new BizException("线索状态不合法");
        }
    }
}
