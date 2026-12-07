package com.zhyq.park.crm.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.crm.entity.Follow;
import com.zhyq.park.crm.entity.InvCustomer;
import com.zhyq.park.crm.entity.Lead;
import com.zhyq.park.crm.mapper.FollowMapper;
import com.zhyq.park.crm.mapper.InvCustomerMapper;
import com.zhyq.park.crm.mapper.LeadMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * 跟进记录服务:发跟进编号 + 同步回写线索与招商客户的跟进统计。
 * - 支持仅传 invCustomerId（客户管理日常跟进）
 * - 支持传 leadId（线索管理重点跟进，若该线索关联了客户，自动双向回填 invCustomerId 并同步累加客户跟进统计）
 */
@Service
@RequiredArgsConstructor
public class FollowService {

    private static final String NO_PREFIX = "GF-";

    private final FollowMapper followMapper;
    private final LeadMapper leadMapper;
    @Autowired(required = false)
    private InvCustomerMapper invCustomerMapper;

    @Transactional(rollbackFor = Exception.class)
    public Long add(Follow follow) {
        if (follow == null || (follow.getLeadId() == null && follow.getInvCustomerId() == null)) {
            throw new BizException("缺少所属线索或客户");
        }
        Lead lead = null;
        if (follow.getLeadId() != null) {
            lead = leadMapper.selectById(follow.getLeadId());
            if (lead == null) {
                throw new BizException("线索不存在或已删除");
            }
            if (follow.getInvCustomerId() == null && lead.getInvCustomerId() != null) {
                follow.setInvCustomerId(lead.getInvCustomerId());
            }
        }
        if (follow.getInvCustomerId() != null && invCustomerMapper != null) {
            InvCustomer cust = invCustomerMapper.selectById(follow.getInvCustomerId());
            if (cust == null && lead == null) {
                throw new BizException("客户不存在或已删除");
            }
        }
        follow.setId(null);
        follow.setFollowNo(nextFollowNo());
        if (follow.getFollowDate() == null) {
            follow.setFollowDate(LocalDate.now());
        }
        followMapper.insert(follow);

        if (lead != null) {
            LambdaUpdateWrapper<Lead> uw = new LambdaUpdateWrapper<Lead>()
                    .eq(Lead::getId, follow.getLeadId())
                    .setSql("follow_count = COALESCE(follow_count, 0) + 1");
            if (follow.getNextFollow() != null) {
                uw.set(Lead::getNextFollow, follow.getNextFollow());
            }
            leadMapper.update(null, uw);

            leadMapper.update(null, new LambdaUpdateWrapper<Lead>()
                    .eq(Lead::getId, follow.getLeadId())
                    .and(w -> w.isNull(Lead::getLastFollowDate)
                               .or().lt(Lead::getLastFollowDate, follow.getFollowDate()))
                    .set(Lead::getLastFollowDate, follow.getFollowDate()));
        }

        if (follow.getInvCustomerId() != null && invCustomerMapper != null) {
            LambdaUpdateWrapper<InvCustomer> cuw = new LambdaUpdateWrapper<InvCustomer>()
                    .eq(InvCustomer::getId, follow.getInvCustomerId())
                    .setSql("follow_count = COALESCE(follow_count, 0) + 1");
            if (follow.getNextFollow() != null) {
                cuw.set(InvCustomer::getNextFollow, follow.getNextFollow());
            }
            invCustomerMapper.update(null, cuw);

            invCustomerMapper.update(null, new LambdaUpdateWrapper<InvCustomer>()
                    .eq(InvCustomer::getId, follow.getInvCustomerId())
                    .and(w -> w.isNull(InvCustomer::getLastFollowDate)
                               .or().lt(InvCustomer::getLastFollowDate, follow.getFollowDate()))
                    .set(InvCustomer::getLastFollowDate, follow.getFollowDate()));
        }
        return follow.getId();
    }

    /** 下一个跟进编号:GF- + 4 位顺序号。 */
    String nextFollowNo() {
        return NO_PREFIX + String.format("%04d", followMapper.maxNoSeq(NO_PREFIX) + 1);
    }

    static int parseSeq(String followNo) {
        if (followNo == null || !followNo.startsWith(NO_PREFIX)) {
            return 0;
        }
        try {
            return Integer.parseInt(followNo.substring(NO_PREFIX.length()).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
