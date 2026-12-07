package com.zhyq.park.crm.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.controller.InvCustomerController;
import com.zhyq.park.crm.entity.Follow;
import com.zhyq.park.crm.entity.InvCustomer;
import com.zhyq.park.crm.entity.Lead;
import com.zhyq.park.crm.mapper.ChannelMapper;
import com.zhyq.park.crm.mapper.FollowMapper;
import com.zhyq.park.crm.mapper.InvCustomerMapper;
import com.zhyq.park.crm.mapper.LeadMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CrmCustomerLeadFlowTest {

    @Test
    void createLeadFromCustomerLinksCustomerAndCopiesProfile() {
        InvCustomerMapper customerMapper = mock(InvCustomerMapper.class);
        ChannelMapper channelMapper = mock(ChannelMapper.class);
        LeadMapper leadMapper = mock(LeadMapper.class);
        LeadService leadService = mock(LeadService.class);

        InvCustomer cust = new InvCustomer();
        cust.setId(88L);
        cust.setBizType(InvCustomer.BIZ_ECOMMERCE);
        cust.setName("星辰跨境电商");
        cust.setContact("张总");
        cust.setPhone("13800138000");
        cust.setChannelId(12L);
        cust.setChannelName("链家商办");
        cust.setDemandArea("1500平");
        cust.setBudgetPrice("28元/平");
        cust.setDailyOrders("3000单");
        cust.setSalesPlatforms("抖音,淘宝");
        cust.setProductCategories("美妆");
        cust.setRegion("义乌市");
        cust.setAddress("苏溪镇XX路");
        cust.setOwnerName("李明");
        cust.setVisited(1);
        when(customerMapper.selectById(88L)).thenReturn(cust);

        when(leadService.create(any(Lead.class))).thenAnswer(inv -> {
            Lead l = inv.getArgument(0);
            l.setId(501L);
            l.setLeadNo("KH-0501");
            return 501L;
        });
        Lead stored = new Lead();
        stored.setId(501L);
        stored.setLeadNo("KH-0501");
        when(leadMapper.selectById(501L)).thenReturn(stored);

        InvCustomerController ctrl = new InvCustomerController(
                customerMapper, channelMapper, leadMapper, leadService, new ObjectMapper());

        InvCustomerController.CreateLeadBody body = new InvCustomerController.CreateLeadBody(
                null, "2000平", "托管发货", null, "2年", "A区1号仓",
                null, null, "A", null, LeadService.ST_VISITED,
                LocalDateTime.of(2026, 12, 10, 10, 0), "需求已明确，重点推进", null
        );
        Result<Map<String, Object>> res = ctrl.createLeadFromCustomer(88L, body);

        assertEquals(0, res.getCode());
        assertEquals(501L, res.getData().get("id"));
        assertEquals("KH-0501", res.getData().get("leadNo"));
        assertEquals("SHIPPING", res.getData().get("leadCategory"));

        ArgumentCaptor<Lead> captor = ArgumentCaptor.forClass(Lead.class);
        verify(leadService).create(captor.capture());
        Lead created = captor.getValue();
        assertEquals(88L, created.getInvCustomerId());
        assertEquals("SHIPPING", created.getLeadCategory());
        assertEquals("星辰跨境电商", created.getCompany());
        assertEquals("张总", created.getContact());
        assertEquals("13800138000", created.getPhone());
        assertEquals(12L, created.getChannelId());
        assertEquals("链家商办", created.getChannelName());
        assertEquals("2000平", created.getDemandArea());
        assertEquals("28元/平", created.getBudgetPrice());
        assertEquals("3000单", created.getOrderVolume());
        assertEquals("A", created.getGrade());
        assertEquals(LeadService.ST_VISITED, created.getStatus());
        assertNotNull(created.getEcommerceJson());
        assertTrue(created.getEcommerceJson().contains("抖音,淘宝"));
    }

    @Test
    void followServiceSupportsDirectCustomerFollow() {
        FollowMapper followMapper = mock(FollowMapper.class);
        LeadMapper leadMapper = mock(LeadMapper.class);
        InvCustomerMapper invCustomerMapper = mock(InvCustomerMapper.class);

        when(followMapper.maxNoSeq("GF-")).thenReturn(9);
        InvCustomer cust = new InvCustomer();
        cust.setId(66L);
        when(invCustomerMapper.selectById(66L)).thenReturn(cust);
        when(followMapper.insert(any(Follow.class))).thenAnswer(inv -> {
            Follow f = inv.getArgument(0);
            f.setId(1001L);
            return 1;
        });

        FollowService svc = new FollowService(followMapper, leadMapper);
        ReflectionTestUtils.setField(svc, "invCustomerMapper", invCustomerMapper);

        Follow f = new Follow();
        f.setInvCustomerId(66L);
        f.setType("电话");
        f.setContent("日常维护，下月考虑扩仓");
        f.setFollowDate(LocalDate.of(2026, 12, 6));

        Long id = svc.add(f);
        assertEquals(1001L, id);
        assertEquals("GF-0010", f.getFollowNo());
        assertNull(f.getLeadId());
        assertEquals(66L, f.getInvCustomerId());
        verify(leadMapper, never()).update(any(), any());
        verify(invCustomerMapper, times(2)).update(eq(null), any());
    }

    @Test
    void followServiceSyncsInvCustomerWhenFollowingLinkedLead() {
        FollowMapper followMapper = mock(FollowMapper.class);
        LeadMapper leadMapper = mock(LeadMapper.class);
        InvCustomerMapper invCustomerMapper = mock(InvCustomerMapper.class);

        when(followMapper.maxNoSeq("GF-")).thenReturn(20);
        Lead lead = new Lead();
        lead.setId(301L);
        lead.setInvCustomerId(66L);
        when(leadMapper.selectById(301L)).thenReturn(lead);

        InvCustomer cust = new InvCustomer();
        cust.setId(66L);
        when(invCustomerMapper.selectById(66L)).thenReturn(cust);

        when(followMapper.insert(any(Follow.class))).thenAnswer(inv -> {
            Follow f = inv.getArgument(0);
            f.setId(1002L);
            return 1;
        });

        FollowService svc = new FollowService(followMapper, leadMapper);
        ReflectionTestUtils.setField(svc, "invCustomerMapper", invCustomerMapper);

        Follow f = new Follow();
        f.setLeadId(301L);
        f.setType("邀约看仓");
        f.setContent("现场看2号仓，客户满意");

        Long id = svc.add(f);
        assertEquals(1002L, id);
        assertEquals("GF-0021", f.getFollowNo());
        assertEquals(66L, f.getInvCustomerId());
        verify(leadMapper, times(2)).update(eq(null), any());
        verify(invCustomerMapper, times(2)).update(eq(null), any());
    }
}
