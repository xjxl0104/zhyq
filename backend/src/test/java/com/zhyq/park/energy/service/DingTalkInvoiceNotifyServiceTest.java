package com.zhyq.park.energy.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceConfig;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.mapper.EngDingtalkInvoiceConfigMapper;
import com.zhyq.park.energy.mapper.LeaseContractMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DingTalkInvoiceNotifyServiceTest {

    private EngDingtalkInvoiceConfigMapper configMapper;
    private LeaseContractMapper contractMapper;
    private List<String> capturedUrls;
    private List<String> capturedBodies;
    private DingTalkInvoiceNotifyService service;

    @BeforeEach
    void setUp() {
        configMapper = Mockito.mock(EngDingtalkInvoiceConfigMapper.class);
        contractMapper = Mockito.mock(LeaseContractMapper.class);
        capturedUrls = new ArrayList<>();
        capturedBodies = new ArrayList<>();
        service = new DingTalkInvoiceNotifyService(configMapper, contractMapper, new ObjectMapper()) {
            @Override
            protected String sendHttpPost(String targetUrl, String jsonBody) {
                capturedUrls.add(targetUrl);
                capturedBodies.add(jsonBody);
                return "{\"errcode\":0,\"errmsg\":\"ok\"}";
            }
        };
    }

    @Test
    void notifyAfterReceipt_skipsRentStrictly() {
        EngDingtalkInvoiceConfig cfg = new EngDingtalkInvoiceConfig();
        cfg.setEnabled(1);
        cfg.setWebhookUrl("https://oapi.dingtalk.com/robot/send?access_token=abc");
        when(configMapper.selectList(any())).thenReturn(List.of(cfg));

        assertFalse(service.notifyAfterReceipt("RENT", "N-1", "2026-12", "测试租户", "1F", new BigDecimal("1000"), new BigDecimal("1000")));
        assertFalse(service.notifyAfterReceipt("租金", "N-2", "2026-12", "测试租户", "1F", new BigDecimal("1000"), new BigDecimal("1000")));
        assertTrue(capturedUrls.isEmpty());
    }

    @Test
    void notifyAfterReceipt_sendsSignedPayloadWithContractInvoiceInfoForNonRent() {
        EngDingtalkInvoiceConfig cfg = new EngDingtalkInvoiceConfig();
        cfg.setEnabled(1);
        cfg.setWebhookUrl("https://oapi.dingtalk.com/robot/send?access_token=token123");
        cfg.setSecret("SECtestsecret123");
        cfg.setAtMobiles("13800138000,13900139000");
        cfg.setTitlePrefix("【开票提醒】");
        when(configMapper.selectList(any())).thenReturn(List.of(cfg));

        LeaseContract c = new LeaseContract();
        c.setTenantName("广州数智物流有限公司");
        c.setInvoiceTitle("广州数智物流有限公司");
        c.setInvoiceTaxNo("91440101MA59XXXXXX");
        c.setInvoiceType("增值税专用发票");
        c.setInvoiceTaxpayerType("一般纳税人");
        c.setInvoiceBankName("中国工商银行广州分行");
        c.setInvoiceBankAccount("3602000109200123456");
        c.setInvoiceEmail("finance@example.com");
        when(contractMapper.selectList(any())).thenReturn(List.of(c));

        boolean sent = service.notifyAfterReceipt(
                "PROPERTY", "WY-202612-01", "2026-12", "广州数智物流有限公司", "2层A区",
                new BigDecimal("3500.00"), new BigDecimal("3500.00"));

        assertTrue(sent);
        assertEquals(1, capturedUrls.size());
        assertTrue(capturedUrls.get(0).contains("timestamp="));
        assertTrue(capturedUrls.get(0).contains("sign="));
        String body = capturedBodies.get(0);
        assertTrue(body.contains("物业管理费"));
        assertTrue(body.contains("91440101MA59XXXXXX"));
        assertTrue(body.contains("一般纳税人"));
        assertTrue(body.contains("增值税专用发票"));
        assertTrue(body.contains("13800138000"));
        assertTrue(body.contains("finance@example.com"));
    }
}
