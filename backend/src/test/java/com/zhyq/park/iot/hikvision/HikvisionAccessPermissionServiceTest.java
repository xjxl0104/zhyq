package com.zhyq.park.iot.hikvision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.iot.entity.IotAccessGrant;
import com.zhyq.park.iot.entity.IotAccessGrantLog;
import com.zhyq.park.iot.hikvision.HikvisionAccessPermissionService.*;
import com.zhyq.park.iot.mapper.IotAccessGrantLogMapper;
import com.zhyq.park.iot.mapper.IotAccessGrantMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HikvisionAccessPermissionServiceTest {

    @Test
    void buildsUnifiedDoorAndElevatorFloorResourcesAndExtractsTenantFloors() {
        List<Map<String, Object>> res = HikvisionAccessPermissionService.buildResourceInfos(
                List.of(new ResourceRef("door-1", "南门人脸门禁", "1", null, null, null)),
                List.of(
                        new ResourceRef("floor-1-6", "6F", "6", 6, "ele-1", "电梯1"),
                        new ResourceRef("floor-1-6", "6F", "6", 6, "ele-1", "电梯1") // duplicate deduped
                )
        );
        assertEquals(2, res.size());
        assertEquals("door", res.get(0).get("resourceType"));
        assertEquals(List.of(1), res.get(0).get("channelNos"));
        assertEquals("floor", res.get(1).get("resourceType"));
        assertEquals(List.of(6), res.get(1).get("channelNos"));

        assertEquals(List.of(1, 2, 3, 6),
                HikvisionAccessPermissionService.extractFloorsFromRoomNames("102、201、202、301、602、603"));
        assertEquals(List.of(1, 5),
                HikvisionAccessPermissionService.extractFloorsFromRoomNames("5层B~C区"));
    }

    @Test
    void grantsDoorAndElevatorPermissionsAndTriggersHardwareDownload() throws Exception {
        HikvisionArtemisClient client = mock(HikvisionArtemisClient.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        when(client.postArtemisData(eq("/api/acps/v1/auth_config/add"), anyMap()))
                .thenReturn(om.readTree("{\"taskId\":\"cfg-1001\"}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/addition"), anyMap()))
                .thenReturn(om.readTree("{\"taskId\":\"dl-2002\"}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/data/addition"), anyMap()))
                .thenReturn(om.readTree("{}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/start"), anyMap()))
                .thenReturn(om.readTree("{}"));

        HikvisionAccessPermissionService svc = new HikvisionAccessPermissionService(client, grantMapper, logMapper, jdbc, om);
        Map<String, Object> out = svc.grantPermissions(new GrantReq(
                List.of(new PersonBrief("p-001", "张三", "13800138000", "org-1", "云山供应链")),
                10L,
                "广东云山供应链科技有限公司",
                List.of(new ResourceRef("door-1", "1F大堂门禁", "1", null, null, null)),
                List.of(new ResourceRef("fl-1-6", "6F", "6", 6, "ele-1", "电梯1")),
                "2026-12-23 00:00:00",
                "2027-12-23 23:59:59",
                "正常入驻授权",
                true
        ));

        assertEquals(1, out.get("count"));
        assertEquals(IotAccessGrant.SYNC_SYNCED, out.get("syncStatus"));
        assertEquals("cfg-1001", out.get("configTaskId"));
        assertEquals("dl-2002", out.get("downloadTaskId"));
        verify(grantMapper).insert(any(IotAccessGrant.class));
        verify(logMapper).insert(any(IotAccessGrantLog.class));
        verify(client).postArtemisData(eq("/api/acps/v1/authDownload/task/start"), eq(Map.of("taskId", "dl-2002")));
    }

    @Test
    void savesLocalGrantAsPendingHikPermWhenHikvisionWritePermissionMissing() {
        HikvisionArtemisClient client = mock(HikvisionArtemisClient.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        when(client.postArtemisData(eq("/api/acps/v1/auth_config/add"), anyMap()))
                .thenThrow(new RuntimeException("HTTP 403 no permission for api"));

        HikvisionAccessPermissionService svc = new HikvisionAccessPermissionService(client, grantMapper, logMapper, jdbc, om);
        Map<String, Object> out = svc.grantPermissions(new GrantReq(
                List.of(new PersonBrief("p-002", "李四", "13900139000", "org-1", "测试企业")),
                null,
                null,
                List.of(new ResourceRef("door-1", "1F大堂门禁", "1", null, null, null)),
                List.of(),
                "2026-12-23 00:00:00",
                "2027-12-23 23:59:59",
                "",
                true
        ));

        assertEquals(1, out.get("count"));
        assertEquals(IotAccessGrant.SYNC_PENDING_HIK_PERM, out.get("syncStatus"));
        verify(grantMapper).insert(any(IotAccessGrant.class));
        verify(logMapper).insert(any(IotAccessGrantLog.class));
    }
}
