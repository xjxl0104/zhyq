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

    @Test
    void fallsBackToDirectAcpsHardwareDownloadWithAcsAndEcsSplitAndVirtualCard() throws Exception {
        HikvisionArtemisClient client = mock(HikvisionArtemisClient.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        // Simulate park iSC 3.6.9 returning 0x15400001 on auth_config/add
        when(client.postArtemisData(eq("/api/acps/v1/auth_config/add"), anyMap()))
                .thenThrow(new RuntimeException("海康平台返回错误 [0x15400001]：param convert error"));
        // Existing card list empty -> triggers auto virtual card binding
        when(client.postArtemisData(eq("/api/irds/v1/card/advance/cardList"), anyMap()))
                .thenReturn(om.readTree("{\"list\":[]}"));
        when(client.postArtemisData(eq("/api/cis/v1/card/bindings"), anyMap()))
                .thenReturn(om.readTree("{}"));
        // Paired elevator face terminal lookup
        when(client.postArtemisData(eq("/api/resource/v2/door/search"), anyMap()))
                .thenReturn(om.readTree("{\"list\":[{\"name\":\"电梯9\",\"parentIndexCode\":\"acs-elev-9\"}]}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/addition"), eq(Map.of("taskType", 5))))
                .thenReturn(om.readTree("{\"taskId\":\"acs-task-1\"}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/addition"), eq(Map.of("taskType", 1))))
                .thenReturn(om.readTree("{\"taskId\":\"ecs-task-2\"}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/data/addition"), anyMap()))
                .thenReturn(om.readTree("{}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/start"), anyMap()))
                .thenReturn(om.readTree("{}"));

        HikvisionAccessPermissionService svc = new HikvisionAccessPermissionService(client, grantMapper, logMapper, jdbc, om);
        Map<String, Object> out = svc.grantPermissions(new GrantReq(
                List.of(new PersonBrief("p-009", "王五", "13700137000", "org-1", "云山快仓")),
                10L,
                "云山快仓",
                List.of(new ResourceRef("door-gate-1", "大门入口1_门_1", "1", null, "acs-gate-1", null)),
                List.of(new ResourceRef("fl-9-6", "6F", "6", 6, "ecs-elev-9", "电梯9")),
                "2026-12-23 00:00:00",
                "2027-12-23 23:59:59",
                "一键授权",
                true
        ));

        assertEquals(IotAccessGrant.SYNC_SYNCED, out.get("syncStatus"));
        assertEquals("ecs-task-2", out.get("downloadTaskId"));
        verify(client).postArtemisData(eq("/api/cis/v1/card/bindings"), anyMap());
        verify(client).postArtemisData(eq("/api/acps/v1/authDownload/task/start"), eq(Map.of("taskId", "acs-task-1")));
        verify(client).postArtemisData(eq("/api/acps/v1/authDownload/task/start"), eq(Map.of("taskId", "ecs-task-2")));
    }

    @Test
    void infersChineseFloorsAndImportsExistingHikvisionStockIntoGrantLedger() throws Exception {
        assertEquals(List.of(1, 6), HikvisionAccessPermissionService.inferFloorsFromOrgPath("广州椰林海鲜码头产业园/云山快仓/六楼员工/正式员工", List.of(1, 2, 3, 4, 5, 6, 7, 8)));
        assertEquals(List.of(1, 8), HikvisionAccessPermissionService.inferFloorsFromOrgPath("广州椰林海鲜码头产业园/施工单位/八楼施工单位", List.of(1, 2, 3, 4, 5, 6, 7, 8)));
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8), HikvisionAccessPermissionService.inferFloorsFromOrgPath("广州椰林海鲜码头产业园/物业办公室", List.of(1, 2, 3, 4, 5, 6, 7, 8)));

        HikvisionArtemisClient client = mock(HikvisionArtemisClient.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        when(client.postArtemisData(eq("/api/resource/v1/org/orgList"), anyMap()))
                .thenReturn(om.readTree("{\"list\":[{\"orgIndexCode\":\"org-6f\",\"orgName\":\"六楼员工\",\"orgPath\":\"产业园/云山快仓/六楼员工\"}]}"));
        when(client.postArtemisData(eq("/api/resource/v2/door/search"), anyMap()))
                .thenReturn(om.readTree("{\"list\":[{\"indexCode\":\"door-1\",\"name\":\"大门入口1_门_1\",\"channelNo\":\"1\",\"parentIndexCode\":\"acs-1\"}]}"));
        when(client.postArtemisData(eq("/api/resource/v2/ecsDevice/search"), anyMap()))
                .thenReturn(om.readTree("{\"list\":[{\"indexCode\":\"ecs-9\",\"name\":\"电梯9\"}]}"));
        when(client.postArtemisData(eq("/api/resource/v2/floor/search"), anyMap()))
                .thenReturn(om.readTree("{\"total\":2,\"list\":[{\"indexCode\":\"fl-1\",\"name\":\"1F\",\"floorNo\":1,\"channelNo\":\"1\",\"parentIndexCode\":\"ecs-9\"},{\"indexCode\":\"fl-6\",\"name\":\"6F\",\"floorNo\":6,\"channelNo\":\"6\",\"parentIndexCode\":\"ecs-9\"}]}"));
        when(client.postArtemisData(eq("/api/resource/v1/card/cardList"), anyMap()))
                .thenReturn(om.readTree("{\"total\":1,\"list\":[{\"personId\":\"p-100\",\"cardNo\":\"9990000434\",\"useStatus\":1,\"startDate\":\"2026-08-27T00:00:00+08:00\",\"endDate\":\"2037-12-31T23:59:59+08:00\"}]}"));
        when(client.postArtemisData(eq("/api/resource/v2/person/personList"), anyMap()))
                .thenReturn(om.readTree("{\"total\":1,\"list\":[{\"personId\":\"p-100\",\"personName\":\"周小脚\",\"orgIndexCode\":\"org-6f\",\"faceNum\":1}]}"));
        when(grantMapper.selectList(isNull())).thenReturn(List.of());

        HikvisionAccessPermissionService svc = new HikvisionAccessPermissionService(client, grantMapper, logMapper, jdbc, om);
        Map<String, Object> res = svc.importExistingFromHikvision(false);

        assertEquals(1, res.get("totalHikPersons"));
        assertEquals(1, res.get("imported"));
        assertEquals(1, res.get("withFaceCount"));
        assertEquals(1, res.get("withCardCount"));
        assertEquals(1, res.get("withFloorCount"));
        verify(grantMapper).insert(any(IotAccessGrant.class));
        verify(logMapper).insert(any(IotAccessGrantLog.class));
    }

    @Test
    void parsesFloorRangesMultiFloorsRoomsAndTempWorkerFromOrgPath() {
        List<Integer> all = List.of(1, 2, 3, 4, 5, 6, 7, 8);
        assertEquals(List.of(1, 2, 3), HikvisionAccessPermissionService.inferFloorsFromOrgPath("产业园 / 云山快仓 / 1-3楼", all));
        assertEquals(List.of(1, 2, 3), HikvisionAccessPermissionService.inferFloorsFromOrgPath("产业园 / 云山快仓 / 2、3楼员工", all));
        assertEquals(List.of(1, 6), HikvisionAccessPermissionService.inferFloorsFromOrgPath("产业园 / 云山快仓 / 602仓", all));
        assertEquals(List.of(1), HikvisionAccessPermissionService.inferFloorsFromOrgPath("产业园 / 云山快仓 / 1楼", all));
        assertEquals(IotAccessGrant.WORKER_TEMP, HikvisionAccessPermissionService.inferWorkerTypeFromOrgPath("产业园 / 云山快仓 / 六楼 / 临时工"));
        assertEquals(IotAccessGrant.WORKER_REGULAR, HikvisionAccessPermissionService.inferWorkerTypeFromOrgPath("产业园 / 云山快仓 / 六楼 / 正式员工"));
    }

    @Test
    void extractsElevatorNumbersAcrossNamingVariantsAndResyncsSingleElevator() throws Exception {
        assertEquals(12, HikvisionAccessPermissionService.extractElevatorNumber("电梯12"));
        assertEquals(12, HikvisionAccessPermissionService.extractElevatorNumber("12号电梯"));
        assertEquals(12, HikvisionAccessPermissionService.extractElevatorNumber("12#电梯"));
        assertEquals(12, HikvisionAccessPermissionService.extractElevatorNumber("12梯_门_1"));
        assertEquals(9, HikvisionAccessPermissionService.extractElevatorNumber("9号梯"));

        HikvisionArtemisClient client = mock(HikvisionArtemisClient.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        IotAccessGrant g = new IotAccessGrant();
        g.setId(1L);
        g.setPersonId("p-12");
        g.setPersonName("王木宗");
        g.setStatus(IotAccessGrant.ST_ACTIVE);
        g.setFloorCodesJson(om.writeValueAsString(List.of(
                new ResourceRef("fl-12-1", "1F", "1", 1, "ecs-12", "12号电梯"),
                new ResourceRef("fl-12-6", "6F", "6", 6, "ecs-12", "12号电梯"),
                new ResourceRef("fl-9-6", "6F", "6", 6, "ecs-9", "9号电梯")
        )));
        when(grantMapper.selectList(any())).thenReturn(List.of(g));
        when(client.postArtemisData(eq("/api/resource/v2/ecsDevice/search"), anyMap()))
                .thenReturn(om.readTree("{\"list\":[{\"indexCode\":\"ecs-12\",\"name\":\"12号电梯\"}]}"));
        when(client.postArtemisData(eq("/api/acps/v1/auth_config/add"), anyMap()))
                .thenThrow(new RuntimeException("0x15400001 param convert error"));
        when(client.postArtemisData(eq("/api/resource/v2/door/search"), anyMap()))
                .thenReturn(om.readTree("{\"list\":[{\"name\":\"12号电梯\",\"parentIndexCode\":\"acs-12\"}]}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/addition"), eq(Map.of("taskType", 5))))
                .thenReturn(om.readTree("{\"taskId\":\"acs-12-task\"}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/addition"), eq(Map.of("taskType", 1))))
                .thenReturn(om.readTree("{\"taskId\":\"ecs-12-task\"}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/data/addition"), anyMap()))
                .thenReturn(om.readTree("{}"));
        when(client.postArtemisData(eq("/api/acps/v1/authDownload/task/start"), anyMap()))
                .thenReturn(om.readTree("{}"));

        HikvisionAccessPermissionService svc = new HikvisionAccessPermissionService(client, grantMapper, logMapper, jdbc, om);
        Map<String, Object> out = svc.resyncSingleElevator("ecs-12");

        assertEquals("12号电梯", out.get("elevatorName"));
        assertEquals(1, out.get("personCount"));
        assertEquals(1, out.get("batchCount"));
        verify(client).postArtemisData(eq("/api/acps/v1/authDownload/task/start"), eq(Map.of("taskId", "acs-12-task")));
        verify(client).postArtemisData(eq("/api/acps/v1/authDownload/task/start"), eq(Map.of("taskId", "ecs-12-task")));
    }
}
