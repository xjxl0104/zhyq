package com.zhyq.park.tenant.service;

import com.zhyq.park.building.controller.RoomController;
import com.zhyq.park.building.entity.Room;
import com.zhyq.park.building.mapper.FloorMapper;
import com.zhyq.park.building.mapper.RoomMapper;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.space.service.SpaceSyncService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class RoomStatsAndLicenseOcrTest {

    @Test
    void computesRoomStatsStrictlyByRentAreaAndTotalDenominator() {
        RoomMapper roomMapper = Mockito.mock(RoomMapper.class);
        Room r1 = new Room();
        r1.setStatus(5); // 在租
        r1.setRentArea(new BigDecimal("4700"));
        r1.setBuildArea(new BigDecimal("5000"));
        Room r2 = new Room();
        r2.setStatus(1); // 可租
        r2.setRentArea(new BigDecimal("4100"));
        r2.setBuildArea(new BigDecimal("4100"));
        Room r3 = new Room();
        r3.setStatus(2); // 锁定（旧逻辑漏算分母导致出租率虚高）
        r3.setRentArea(new BigDecimal("1200"));
        r3.setBuildArea(new BigDecimal("1200"));

        when(roomMapper.selectList(any())).thenReturn(List.of(r1, r2, r3));

        RoomController controller = new RoomController(
                roomMapper, Mockito.mock(FloorMapper.class), Mockito.mock(SpaceSyncService.class));
        Result<Map<String, Object>> res = controller.stats(1L, 10L);
        Map<String, Object> stats = res.getData();

        assertEquals(3, stats.get("totalRoom"));
        assertEquals(1, stats.get("rentedCount"));
        assertEquals(new BigDecimal("10000.00"), stats.get("manageArea"));
        assertEquals(new BigDecimal("4700.00"), stats.get("rentArea"));
        assertEquals(new BigDecimal("47.0"), stats.get("rentRate"));
        assertFalse(stats.containsKey("avgPrice"));
    }

    @Test
    void extractsChineseBusinessLicenseFieldsFromOcrText() {
        String sampleOcr = """
                营业执照
                统一社会信用代码
                91440101MA59CKWN6A
                名 称 广东云山供应链科技有限公司
                类 型 有限责任公司(自然人投资或控股)
                法定代表人 张建华
                成立日期 2021年05月18日
                住 所 广州市花都区新华街南北商贸城自编02房
                经营范围 供应链管理服务；普通货物仓储服务
                """;

        TenantLicenseOcrService.LicenseFields fields = TenantLicenseOcrService.parseLicenseText(sampleOcr);
        assertEquals("广东云山供应链科技有限公司", fields.name());
        assertEquals("91440101MA59CKWN6A", fields.creditCode());
        assertEquals("张建华", fields.legalPerson());
        assertEquals("2021-05-18", fields.establishDate());
        assertTrue(fields.regAddress().contains("广州市花都区新华街南北商贸城自编02房"));
        assertEquals("供应链物流", fields.industry());
    }
}
