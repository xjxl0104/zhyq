package com.zhyq.park.iot.hikvision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.iot.entity.*;
import com.zhyq.park.iot.hikvision.HikvisionAccessOrgAndPortalService.*;
import com.zhyq.park.iot.hikvision.HikvisionAccessPermissionService.ResourceRef;
import com.zhyq.park.iot.mapper.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HikvisionAccessOrgAndPortalServiceTest {

    @Test
    void enrollToOrgAutomaticallyInheritsOrgDoorsAndFloors() throws Exception {
        HikvisionArtemisClient artemis = mock(HikvisionArtemisClient.class);
        HikvisionAccessService accessSvc = mock(HikvisionAccessService.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        IotAccessOrgMapper orgMapper = mock(IotAccessOrgMapper.class);
        IotAccessInactivityRuleMapper ruleMapper = mock(IotAccessInactivityRuleMapper.class);
        IotAccessTenantAccountMapper acctMapper = mock(IotAccessTenantAccountMapper.class);
        IotAccessEnrollRequestMapper reqMapper = mock(IotAccessEnrollRequestMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        HikvisionAccessPermissionService permSvc = new HikvisionAccessPermissionService(artemis, grantMapper, logMapper, jdbc, om);
        HikvisionAccessOrgAndPortalService svc = new HikvisionAccessOrgAndPortalService(
                artemis, accessSvc, permSvc, orgMapper, grantMapper, ruleMapper, acctMapper, reqMapper,
                new BCryptPasswordEncoder(), jdbc);

        IotAccessOrg org = new IotAccessOrg();
        org.setId(5L);
        org.setOrgName("云山供应链临时装卸组");
        org.setHikOrgIndexCode("hik-org-5");
        org.setTenantRefId(10L);
        org.setTenantName("广东云山供应链科技有限公司");
        org.setDoorCodesJson(om.writeValueAsString(List.of(new ResourceRef("door-1", "1F大堂", "1", null, null, null))));
        org.setFloorCodesJson(om.writeValueAsString(List.of(new ResourceRef("fl-1-6", "6F", "6", 6, "ele-1", "电梯1"))));
        org.setDefaultValidDays(30);
        org.setFollowContractEnd(0);
        org.setDefaultWorkerType(IotAccessGrant.WORKER_TEMP);
        when(orgMapper.selectById(5L)).thenReturn(org);

        when(artemis.postArtemisData(eq("/api/resource/v2/person/single/add"), anyMap()))
                .thenReturn(om.readTree("{\"personId\":\"p-temp-1\"}"));
        when(artemis.postArtemisData(eq("/api/acps/v1/auth_config/add"), anyMap()))
                .thenReturn(om.readTree("{\"taskId\":\"cfg-1\"}"));
        when(artemis.postArtemisData(eq("/api/acps/v1/authDownload/task/addition"), anyMap()))
                .thenReturn(om.readTree("{\"taskId\":\"dl-1\"}"));
        when(artemis.postArtemisData(eq("/api/acps/v1/authDownload/data/addition"), anyMap()))
                .thenReturn(om.readTree("{}"));
        when(artemis.postArtemisData(eq("/api/acps/v1/authDownload/task/start"), anyMap()))
                .thenReturn(om.readTree("{}"));

        Map<String, Object> res = svc.enrollPersonToOrg(new OrgEnrollReq(
                5L, null, "王临时", "13800138001", "1", null, null, null, null, null, 0, null, null, "临时装卸两天"));

        assertEquals("p-temp-1", res.get("personId"));
        assertEquals(IotAccessGrant.SYNC_SYNCED, res.get("syncStatus"));
        verify(grantMapper).insert(argThat((IotAccessGrant g) ->
                Long.valueOf(5L).equals(g.getOrgRefId())
                        && IotAccessGrant.WORKER_TEMP.equals(g.getWorkerType())
                        && g.getDoorNames().contains("1F大堂")
                        && g.getFloorNames().contains("6F")
        ));
    }

    @Test
    void inactivityScanExpiresStaleWorkerAndRestoreResetsPassTime() throws Exception {
        HikvisionArtemisClient artemis = mock(HikvisionArtemisClient.class);
        HikvisionAccessService accessSvc = mock(HikvisionAccessService.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        IotAccessOrgMapper orgMapper = mock(IotAccessOrgMapper.class);
        IotAccessInactivityRuleMapper ruleMapper = mock(IotAccessInactivityRuleMapper.class);
        IotAccessTenantAccountMapper acctMapper = mock(IotAccessTenantAccountMapper.class);
        IotAccessEnrollRequestMapper reqMapper = mock(IotAccessEnrollRequestMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        HikvisionAccessPermissionService permSvc = new HikvisionAccessPermissionService(artemis, grantMapper, logMapper, jdbc, om);
        HikvisionAccessOrgAndPortalService svc = new HikvisionAccessOrgAndPortalService(
                artemis, accessSvc, permSvc, orgMapper, grantMapper, ruleMapper, acctMapper, reqMapper,
                new BCryptPasswordEncoder(), jdbc);

        IotAccessInactivityRule rule = new IotAccessInactivityRule();
        rule.setId(1L);
        rule.setEnabled(1);
        rule.setInactiveDays(7);
        rule.setApplyScope(IotAccessInactivityRule.SCOPE_ALL);
        when(ruleMapper.selectById(1L)).thenReturn(rule);
        when(artemis.resolveConfig()).thenReturn(new HikvisionArtemisClient.ResolvedConfig(true, "env", "https://hik.dipark.tech", "ak", "sk", "wss", ""));

        // 批量事件拉取为空（模拟翻页截断），再逐人复核：p-stale 确实 0 条，p-saved-by-recheck 有近 2 天刷脸记录被救回
        when(accessSvc.searchDoorEvents(isNull(), isNull(), isNull(), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(new HikvisionAccessService.DoorEventPageResult(0, 1, 500, List.of()));
        when(accessSvc.searchDoorEvents(isNull(), isNull(), eq(List.of("p-stale")), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(new HikvisionAccessService.DoorEventPageResult(0, 1, 10, List.of()));
        when(accessSvc.searchDoorEvents(isNull(), eq("赵零工"), isNull(), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(new HikvisionAccessService.DoorEventPageResult(0, 1, 20, List.of()));
        when(accessSvc.searchDoorEvents(isNull(), isNull(), eq(List.of("p-saved")), anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(new HikvisionAccessService.DoorEventPageResult(1, 1, 10, List.of(
                        new HikvisionAccessService.DoorEventItem("e1", "successFace", "人脸认证通过", 196893,
                                LocalDateTime.now().minusDays(1).toString() + "+08:00",
                                "p-saved", "孙常驻", "", "企业A", "d1", "南门", "", 1, "进", "", "")
                )));

        IotAccessGrant stale = new IotAccessGrant();
        stale.setId(101L);
        stale.setPersonId("p-stale");
        stale.setPersonName("赵零工");
        stale.setStatus(IotAccessGrant.ST_ACTIVE);
        stale.setWorkerType(IotAccessGrant.WORKER_TEMP);
        stale.setInactivityExempt(0);
        stale.setDoorCodesJson(om.writeValueAsString(List.of(new ResourceRef("door-1", "1F大堂", "1", null, null, null))));
        stale.setFloorCodesJson("[]");
        stale.setLastPassTime(LocalDateTime.now().minusDays(9));

        IotAccessGrant savedByRecheck = new IotAccessGrant();
        savedByRecheck.setId(102L);
        savedByRecheck.setPersonId("p-saved");
        savedByRecheck.setPersonName("孙常驻");
        savedByRecheck.setStatus(IotAccessGrant.ST_ACTIVE);
        savedByRecheck.setWorkerType(IotAccessGrant.WORKER_REGULAR);
        savedByRecheck.setInactivityExempt(0);
        savedByRecheck.setDoorCodesJson(om.writeValueAsString(List.of(new ResourceRef("door-1", "1F大堂", "1", null, null, null))));
        savedByRecheck.setFloorCodesJson("[]");
        savedByRecheck.setLastPassTime(LocalDateTime.now().minusDays(10));

        when(grantMapper.selectList(any())).thenReturn(List.of(stale, savedByRecheck));
        when(orgMapper.selectList(any())).thenReturn(List.of());
        when(artemis.postArtemisData(eq("/api/acps/v1/auth_config/delete"), anyMap())).thenReturn(om.readTree("{\"taskId\":\"del-1\"}"));
        when(artemis.postArtemisData(eq("/api/acps/v1/authDownload/task/addition"), anyMap())).thenReturn(om.readTree("{\"taskId\":\"dl-2\"}"));
        when(artemis.postArtemisData(eq("/api/acps/v1/authDownload/data/addition"), anyMap())).thenReturn(om.readTree("{}"));
        when(artemis.postArtemisData(eq("/api/acps/v1/authDownload/task/start"), anyMap())).thenReturn(om.readTree("{}"));

        Map<String, Object> scanRes = svc.scanAndExpireInactiveGrants(true);
        assertEquals(2, scanRes.get("scannedCount"));
        assertEquals(1, scanRes.get("expiredCount"));
        assertEquals(IotAccessGrant.ST_AUTO_EXPIRED, stale.getStatus());
        assertEquals(IotAccessGrant.ST_ACTIVE, savedByRecheck.getStatus());

        // 紧急一键批量恢复 AUTO_EXPIRED 人员，状态回到 ACTIVE 且重置 lastPassTime
        when(grantMapper.selectList(any())).thenReturn(List.of(stale));
        when(artemis.postArtemisData(eq("/api/acps/v1/auth_config/add"), anyMap())).thenReturn(om.readTree("{\"taskId\":\"add-2\"}"));
        Map<String, Object> restoreAllRes = permSvc.restoreAllAutoExpired();
        assertEquals(1, restoreAllRes.get("restoredCount"));
        assertEquals(IotAccessGrant.ST_ACTIVE, stale.getStatus());
        assertNull(stale.getAutoExpiredAt());
        assertTrue(stale.getLastPassTime().isAfter(LocalDateTime.now().minusMinutes(1)));
    }

    @Test
    void doorOnlineUsesLiveStatesAndRecentPassActivityWhenNmsIsStale() throws Exception {
        HikvisionArtemisClient artemis = mock(HikvisionArtemisClient.class);
        ObjectMapper om = new ObjectMapper();
        when(artemis.postArtemisData(eq("/api/resource/v2/door/search"), anyMap())).thenReturn(om.readTree("""
                {
                  "total": 2,
                  "list": [
                    {"indexCode": "door-e1", "name": "电梯1_门_1", "parentIndexCode": "dev-e1", "channelNo": "1"},
                    {"indexCode": "door-e2", "name": "电梯2_门_1", "parentIndexCode": "dev-e2", "channelNo": "1"}
                  ]
                }
                """));
        // NMS 回报 online=0（或未监控），但 door-e1 有实时关门态(2)，door-e2 有近 24h 真实刷脸事件
        when(artemis.postArtemisData(eq("/api/nms/v1/online/acs_device/get"), anyMap())).thenReturn(om.readTree("""
                {
                  "list": [
                    {"indexCode": "dev-e1", "online": 0, "ip": "192.168.10.11", "deviceType": "DS-K1T770M"},
                    {"indexCode": "dev-e2", "online": 0, "ip": "192.168.10.12", "deviceType": "DS-K1T770M"}
                  ]
                }
                """));
        when(artemis.postArtemisData(eq("/api/acs/v1/door/states"), anyMap())).thenReturn(om.readTree("""
                {
                  "authDoorList": [
                    {"doorIndexCode": "door-e1", "doorState": 2}
                  ]
                }
                """));
        when(artemis.postArtemisData(eq("/api/acs/v2/door/events"), anyMap())).thenReturn(om.readTree("""
                {
                  "list": [
                    {"doorIndexCode": "door-e2", "eventTime": "2026-12-23T10:00:00+08:00"}
                  ]
                }
                """));

        HikvisionAccessService svc = new HikvisionAccessService(artemis);
        HikvisionAccessService.DoorPageResult res = svc.listDoors(null, 1, 50);
        assertEquals(2, res.onlineCount());
        assertEquals(0, res.offlineCount());
        assertTrue(res.list().stream().allMatch(d -> Integer.valueOf(1).equals(d.online())));
    }

    @Test
    void strictlyFollowsHikvisionOrgTreeAndSeparatesYunshanFloorSubOrgs() throws Exception {
        HikvisionArtemisClient artemis = mock(HikvisionArtemisClient.class);
        HikvisionAccessService accessSvc = mock(HikvisionAccessService.class);
        IotAccessGrantMapper grantMapper = mock(IotAccessGrantMapper.class);
        IotAccessGrantLogMapper logMapper = mock(IotAccessGrantLogMapper.class);
        IotAccessOrgMapper orgMapper = mock(IotAccessOrgMapper.class);
        IotAccessInactivityRuleMapper ruleMapper = mock(IotAccessInactivityRuleMapper.class);
        IotAccessTenantAccountMapper acctMapper = mock(IotAccessTenantAccountMapper.class);
        IotAccessEnrollRequestMapper reqMapper = mock(IotAccessEnrollRequestMapper.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectMapper om = new ObjectMapper();

        // 模拟海康真实组织树：云山快仓下按楼层拆分为 1楼 / 6楼 / 6楼临时工
        when(artemis.postArtemisData(eq("/api/resource/v1/org/orgList"), anyMap())).thenReturn(om.readTree("""
                {
                  "total": 4,
                  "list": [
                    {"orgIndexCode": "root", "orgName": "广州椰林海鲜码头产业园", "parentOrgIndexCode": ""},
                    {"orgIndexCode": "ys", "orgName": "云山快仓", "parentOrgIndexCode": "root"},
                    {"orgIndexCode": "ys-1f", "orgName": "1楼员工", "parentOrgIndexCode": "ys"},
                    {"orgIndexCode": "ys-6f-tmp", "orgName": "6楼临时工", "parentOrgIndexCode": "ys"}
                  ]
                }
                """));
        when(accessSvc.listDoors(isNull(), eq(1), eq(200))).thenReturn(
                new HikvisionAccessService.DoorPageResult(1, 1, 0, 1, 200, List.of(
                        new HikvisionAccessService.DoorItem("door-1", "大门入口1", "acs-1", "", "", "", "", "", "1", "", 1, "在线", 2, "关")
                )));
        when(accessSvc.listElevators(isNull())).thenReturn(
                new HikvisionAccessService.ElevatorOverviewResult(1, 1, 0, 3, List.of(
                        new HikvisionAccessService.ElevatorControllerItem("ecs-1", "电梯1", "DS-K2210", "", "", 1, "在线", 3, List.of(
                                new HikvisionAccessService.FloorItem("fl-1", "1F", 1, "1", "ecs-1"),
                                new HikvisionAccessService.FloorItem("fl-2", "2F", 2, "2", "ecs-1"),
                                new HikvisionAccessService.FloorItem("fl-6", "6F", 6, "6", "ecs-1")
                        ))
                )));
        when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.of(
                "id", 10L, "name", "广东云山供应链科技有限公司", "room_names", "102、201、602"
        )));
        when(orgMapper.selectList(any())).thenReturn(List.of());
        when(grantMapper.selectList(any())).thenReturn(List.of());

        List<IotAccessOrg> inserted = new java.util.ArrayList<>();
        doAnswer(inv -> {
            IotAccessOrg o = inv.getArgument(0);
            o.setId((long) (inserted.size() + 1));
            inserted.add(o);
            return 1;
        }).when(orgMapper).insert(any(IotAccessOrg.class));

        HikvisionAccessPermissionService permSvc = new HikvisionAccessPermissionService(artemis, grantMapper, logMapper, jdbc, om);
        HikvisionAccessOrgAndPortalService svc = new HikvisionAccessOrgAndPortalService(
                artemis, accessSvc, permSvc, orgMapper, grantMapper, ruleMapper, acctMapper, reqMapper,
                new BCryptPasswordEncoder(), jdbc);

        Map<String, Object> out = svc.importHikOrgs(true);
        assertEquals(4, out.get("total"));

        IotAccessOrg f1 = inserted.stream().filter(o -> "ys-1f".equals(o.getHikOrgIndexCode())).findFirst().orElseThrow();
        IotAccessOrg f6 = inserted.stream().filter(o -> "ys-6f-tmp".equals(o.getHikOrgIndexCode())).findFirst().orElseThrow();
        // 严格按各自子组织楼层分配：1楼员工只含 1F（不含 2F/6F），6楼临时工只含 1F+6F（不含 2F）且默认为临时工
        assertTrue(f1.getFloorNames().contains("1F"));
        assertFalse(f1.getFloorNames().contains("6F"));
        assertFalse(f1.getFloorNames().contains("2F"));
        assertTrue(f6.getFloorNames().contains("6F"));
        assertFalse(f6.getFloorNames().contains("2F"));
        assertEquals(IotAccessGrant.WORKER_TEMP, f6.getDefaultWorkerType());
    }
}
