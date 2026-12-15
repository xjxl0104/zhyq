package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class ZhirenOutboxDispatchTest {
    @BeforeAll
    static void metadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), V3Entities.ZhirenOutbox.class);
    }

    @Test
    void disabledGatewayDoesNotAcknowledgeFinancialMessages() {
        var mapper = mock(V3Mappers.ZhirenOutboxMapper.class);
        var client = mock(ZhirenPayrollClient.class);
        var service = service(mapper, client, false);
        assertEquals(0, service.dispatchPendingZhirenOutboxBatch(5).get("delivered"));
        verifyNoInteractions(mapper, client);
    }

    @Test
    void failedAcknowledgementAtRetryLimitBecomesDeadLetter() throws Exception {
        var mapper = mock(V3Mappers.ZhirenOutboxMapper.class);
        var client = mock(ZhirenPayrollClient.class);
        var service = service(mapper, client, true);
        var row = new V3Entities.ZhirenOutbox();
        row.setId(8L);
        row.setRetryCount(4);
        row.setSyncStatus("QUEUED_RETRY");
        row.setUpdatedAt(LocalDateTime.of(2026, 12, 1, 0, 0));
        when(client.configured()).thenReturn(true);
        when(mapper.selectList(any())).thenReturn(List.of(row));
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new IOException("Mismatched acknowledgement")).when(client).deliver(row);
        assertEquals(1, service.dispatchPendingZhirenOutboxBatch(5).get("deadLetter"));
        verify(mapper, times(2)).update(isNull(), any());
    }

    private static MktV3OpsSlaAndZhirenGatewayService service(V3Mappers.ZhirenOutboxMapper mapper,
                                                             ZhirenPayrollClient client, boolean enabled) {
        var service = new MktV3OpsSlaAndZhirenGatewayService(null, null);
        ReflectionTestUtils.setField(service, "zhirenOutboxMapper", mapper);
        ReflectionTestUtils.setField(service, "payrollClient", client);
        ReflectionTestUtils.setField(service, "zhirenGatewayEnabled", enabled);
        return service;
    }
}
