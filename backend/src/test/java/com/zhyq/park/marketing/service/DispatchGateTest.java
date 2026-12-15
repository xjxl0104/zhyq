package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.mapper.MktServiceContractMapper;
import com.zhyq.park.marketing.mapper.MktWarehouseMapper;
import com.zhyq.park.marketing.open.ErpConnectionService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 分派客户入口的准入：B、C 级、冻结新客、未实缴保证金或未过准入四关的仓不能承接新客户。 */
class DispatchGateTest {

    private MktWarehouseMapper warehouses = mock(MktWarehouseMapper.class);
    private CustomerMapper customers = mock(CustomerMapper.class);
    private ErpConnectionService erpConnections = mock(ErpConnectionService.class);
    private V3Mappers.WarehouseDispatchExtMapper dispatchExtMapper = mock(V3Mappers.WarehouseDispatchExtMapper.class);
    private MktCustomerAssignmentService service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), V3Entities.WarehouseDispatchExt.class);
        service = new MktCustomerAssignmentService(customers, warehouses, mock(MktServiceContractMapper.class),
                mock(MktAuditService.class), mock(MktCustomerProgressService.class));
        ReflectionTestUtils.setField(service, "erpConnections", erpConnections);
        ReflectionTestUtils.setField(service, "dispatchExtMapper", dispatchExtMapper);
        MktWarehouse warehouse = new MktWarehouse();
        warehouse.setId(11L);
        warehouse.setJoinStatus(MktWarehouseOnboardingService.JS_ONLINE);
        warehouse.setErpStatus(MktWarehouseOnboardingService.ERP_LIVE);
        when(warehouses.selectForUpdate(11L)).thenReturn(warehouse);
        when(erpConnections.canDispatch(any(), any())).thenReturn(true);
    }

    private V3Entities.WarehouseDispatchExt ext(String tier, int frozen, String deposit, int gates) {
        V3Entities.WarehouseDispatchExt ext = new V3Entities.WarehouseDispatchExt();
        ext.setWarehouseId(11L);
        ext.setTierGrade(tier);
        ext.setFreezeNewLeads(frozen);
        ext.setDepositBalance(new BigDecimal(deposit));
        ext.setErpPassed4gates(gates);
        return ext;
    }

    @Test
    @DisplayName("分派入口与询价入口同一道准入：64 分以下的 B 级与 C 级、冻结新客、未实缴保证金、未过四关均被拦截")
    void assignmentAppliesTheSameAdmissionAsInquiry() {
        when(dispatchExtMapper.selectById(11L)).thenReturn(ext("B", 1, "50000.00", 1));
        assertDoesNotThrow(() -> service.requireAvailableWarehouse(11L, null), "开关关闭时保持原行为");

        ReflectionTestUtils.setField(service, "dispatchGateEnabled", true);
        assertThrows(BizException.class, () -> service.requireAvailableWarehouse(11L, null));
        when(dispatchExtMapper.selectById(11L)).thenReturn(ext("C", 1, "50000.00", 1));
        assertThrows(BizException.class, () -> service.requireAvailableWarehouse(11L, null));
        when(dispatchExtMapper.selectById(11L)).thenReturn(ext("A", 1, "50000.00", 1));
        assertThrows(BizException.class, () -> service.requireAvailableWarehouse(11L, null), "A 级但被冻结新客");
        when(dispatchExtMapper.selectById(11L)).thenReturn(ext("A", 0, "0.00", 1));
        assertThrows(BizException.class, () -> service.requireAvailableWarehouse(11L, null), "保证金未实缴");
        when(dispatchExtMapper.selectById(11L)).thenReturn(ext("A", 0, "50000.00", 0));
        assertThrows(BizException.class, () -> service.requireAvailableWarehouse(11L, null), "未过准入四关");
        when(dispatchExtMapper.selectById(11L)).thenReturn(null);
        assertThrows(BizException.class, () -> service.requireAvailableWarehouse(11L, null), "未完成准入登记");

        when(dispatchExtMapper.selectById(11L)).thenReturn(ext("A", 0, "50000.00", 1));
        assertEquals(11L, service.requireAvailableWarehouse(11L, null).getId());
        when(dispatchExtMapper.selectById(11L)).thenReturn(ext("S", 0, "50000.00", 1));
        assertEquals(11L, service.requireAvailableWarehouse(11L, null).getId());
    }
}
