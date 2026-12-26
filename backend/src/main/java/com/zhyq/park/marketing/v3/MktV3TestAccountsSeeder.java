package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.marketing.entity.MktCredential;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.mapper.MktCredentialMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktWarehouseMapper;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 仅限开发或测试环境显式启用，由环境提供测试口令。 */
@Slf4j
@Component
@RequiredArgsConstructor
@Profile("(dev | test) & !prod & !production")
@ConditionalOnProperty(name = "zhyq.marketing.v3.seed-test-accounts", havingValue = "true")
public class MktV3TestAccountsSeeder implements ApplicationRunner {

    @Value("${zhyq.marketing.v3.test-account-password}")
    private String testPassword;

    private final MktPromoterMapper promoterMapper;
    private final MktCredentialMapper credentialMapper;
    private final MktWarehouseMapper warehouseMapper;
    private final V3Mappers.PromoterTrackExtMapper trackExtMapper;
    private final V3Mappers.WarehouseDispatchExtMapper whExtMapper;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(ApplicationArguments args) {
        try {
            seedAllTestAccounts();
        } catch (Exception e) {
            log.warn("[mkt-v3-seed] 全角色测试账号群初始化跳过: {}", e.getMessage());
        }
    }

    public void seedAllTestAccounts() {
        if (testPassword == null || testPassword.isBlank()) {
            throw new IllegalStateException("测试账号密码不能为空");
        }
        String bcryptHash = passwordEncoder.encode(testPassword);

        // 1. 测试直营经理 M（主组）与跨组直营经理 M2（用于跨组 48h 审核拦截与离职交接）
        MktPromoter testM = ensurePromoter("m", "测试直营经理M", "TDBFF9GJ", "M2", null, "p:test_m_001", bcryptHash, 1);
        ensureTrack(testM.getId(), "INT_M", "M2", null, "ZR-TEST-M01");

        MktPromoter testM2 = ensurePromoter("m2", "测试跨组直营经理M2", "JLT74XNX", "M2", null, "13900001002", bcryptHash, 1);
        ensureTrack(testM2.getId(), "INT_M", "M2", null, "ZR-TEST-M02");

        // 2. 测试直营专员 D (D2) 与资深直营 D3（上级均挂测试直营经理 M）
        MktPromoter testD = ensurePromoter("d", "测试直营专员D", "X2U7Y76J", "D2", testM, "p:test_d_001", bcryptHash, 1);
        ensureTrack(testD.getId(), "INT_D", "D2", null, "ZR-TEST-D01");

        MktPromoter testD3 = ensurePromoter("d3", "测试资深直营D3", "3EYXXYUH", "D3", testM, "13900001003", bcryptHash, 1);
        ensureTrack(testD3.getId(), "INT_D", "D3", null, "ZR-TEST-D03");

        // 3. 测试外部 P4（归口直营 M）
        MktPromoter testP4 = ensurePromoter("p4", "测试P4事业部总监", "CV4WKHMW", "P4", null, "p:test_p4_001", bcryptHash, 0);
        ensureTrack(testP4.getId(), "EXT_P", null, testM.getId(), null);

        // 4. 测试外部 P3（上级 P4，归口直营 D）
        MktPromoter testP3 = ensurePromoter("p3", "测试P3资深招商经理", "DR9NU5JG", "P3", testP4, "p:test_p3_001", bcryptHash, 0);
        ensureTrack(testP3.getId(), "EXT_P", null, testD.getId(), null);

        // 5. 测试外部 P2（上级 P3，归口直营 D）
        MktPromoter testP2 = ensurePromoter("p2", "测试P2高级招商主管", "45ECHMKN", "P2", testP3, "p:test_p2_001", bcryptHash, 0);
        ensureTrack(testP2.getId(), "EXT_P", null, testD.getId(), null);

        // 6. 测试外部 P1（上级 P2，归口直营 D）
        MktPromoter testP1 = ensurePromoter("p1", "测试P1招商专员", "DNE5ZQAU", "P1", testP2, "p:test_p1_001", bcryptHash, 0);
        ensureTrack(testP1.getId(), "EXT_P", null, testD.getId(), null);

        // 7. 测试散客 P1（由直营 D 邀请注册的散客 P1，可用于实测拉新/晋升自动跃迁虚拟 P4 池）
        MktPromoter testScatterP1 = ensurePromoter("sp1", "测试散客P1", "JNC4NVS5", "P1", testD, "p:test_sp1_001", bcryptHash, 0);
        ensureTrack(testScatterP1.getId(), "EXT_SCATTER_P1", null, testD.getId(), null);

        // 8. 测试加盟云仓群（S 级主仓 + A 级备选扩仓/迁入仓 + B 级整改/反私接靶子仓；驻仓 P0 统一在云仓模块维护）
        MktWarehouse testWh = ensureWarehouse("WH-TEST-01", "测试示范云仓(S级)", "wh", "华东区", "13900009999", bcryptHash);
        ensureWarehouseDispatchExt(testWh.getId(), "S", new BigDecimal("96.50"), new BigDecimal("1.50"), new BigDecimal("50000.00"), 0);

        MktWarehouse testWh2 = ensureWarehouse("WH-TEST-02", "测试华南备选云仓(A级)", "wh2", "华南区", "13900008802", bcryptHash);
        ensureWarehouseDispatchExt(testWh2.getId(), "A", new BigDecimal("88.00"), new BigDecimal("1.00"), new BigDecimal("50000.00"), 0);

        MktWarehouse testWhB = ensureWarehouse("WH-TEST-B", "测试整改云仓(B级)", "whb", "华中区", "13900008804", bcryptHash);
        ensureWarehouseDispatchExt(testWhB.getId(), "B", new BigDecimal("72.00"), new BigDecimal("0.50"), new BigDecimal("30000.00"), 1);

        log.info("[mkt-v3-seed] V3.1 全角色测试账号群就绪 (M={}, M2={}, D={}, D3={}, P4={}, P3={}, P2={}, P1={}, ScatterP1={}, WH_S={}, WH_A={}, WH_B={})",
                testM.getId(), testM2.getId(), testD.getId(), testD3.getId(), testP4.getId(), testP3.getId(),
                testP2.getId(), testP1.getId(), testScatterP1.getId(), testWh.getId(), testWh2.getId(), testWhB.getId());
    }

    private MktPromoter ensurePromoter(String username, String name, String inviteCode, String positionCode,
                                       MktPromoter parent, String placeholderPhone, String bcryptHash, int isInternal) {
        MktPromoter existing = promoterMapper.selectOne(new LambdaQueryWrapper<MktPromoter>()
                .eq(MktPromoter::getInviteCode, inviteCode).last("limit 1"));
        if (existing == null) {
            MktPromoter p = new MktPromoter();
            p.setTenantId(1L);
            p.setName(name);
            p.setPhone(placeholderPhone);
            p.setInviteCode(inviteCode);
            p.setPositionCode(positionCode);
            p.setPositionSince(LocalDateTime.now());
            p.setParentId(parent == null ? null : parent.getId());
            p.setBindTime(parent == null ? null : LocalDateTime.now());
            p.setStatus(1);
            p.setIsInternal(isInternal);
            p.setSource("v31_test_seed");
            p.setPath("/");
            p.setRemark("V3.1 全角色测试账号（账号:" + username + "）");
            promoterMapper.insert(p);
            String path = (parent == null ? "/" : parent.getPath()) + p.getId() + "/";
            p.setPath(path);
            promoterMapper.updateById(p);
            existing = p;
        }
        ensureCredential("mp", existing.getId(), username, bcryptHash);
        return existing;
    }

    private void ensureTrack(Long promoterId, String staffTrack, String directGrade, Long internalOwnerId, String empNo) {
        V3Entities.PromoterTrackExt ext = trackExtMapper.selectById(promoterId);
        if (ext == null) {
            ext = new V3Entities.PromoterTrackExt();
            ext.setPromoterId(promoterId);
            ext.setTenantId(1L);
            ext.setStaffTrack(staffTrack);
            ext.setDirectGrade(directGrade);
            ext.setInternalOwnerId(internalOwnerId);
            ext.setZhirenEmpNo(empNo);
            ext.setEmploymentStatus("ACTIVE");
            ext.setUpdatedAt(LocalDateTime.now());
            trackExtMapper.insert(ext);
        }
    }

    private MktWarehouse ensureWarehouse(String code, String name, String username, String region, String phone, String bcryptHash) {
        MktWarehouse wh = warehouseMapper.selectOne(new LambdaQueryWrapper<MktWarehouse>()
                .eq(MktWarehouse::getCode, code).last("limit 1"));
        if (wh == null) {
            wh = new MktWarehouse();
            wh.setTenantId(1L);
            wh.setCode(code);
            wh.setName(name);
            wh.setRegion(region);
            wh.setAddress("智慧园区示范仓");
            wh.setContact("测试仓主");
            wh.setPhone(phone);
            wh.setAreaSqm(new BigDecimal("5000.00"));
            wh.setDailyCapacity(20000);
            wh.setCategories("美妆个护,日用百货");
            wh.setJoinStatus(5); // 已上线
            wh.setErpStatus(2);  // 已联通(正式)
            wh.setOrderMode("yunshan");
            wh.setRating(new BigDecimal("5.0"));
            wh.setSettleCycle(3);
            wh.setProjectId(3L);
            wh.setFeeModel("{\"perOrder\":2.20,\"perItem\":0.10}");
            wh.setRemark("V3.1 测试云仓（账号:" + username + "）");
            warehouseMapper.insert(wh);
        } else if (wh.getProjectId() == null) {
            wh.setProjectId(3L);
            warehouseMapper.updateById(wh);
        }
        ensureCredential("wh", wh.getId(), username, bcryptHash);
        return wh;
    }

    private void ensureWarehouseDispatchExt(Long warehouseId, String tierGrade, BigDecimal serviceScore,
                                            BigDecimal dispatchWeight, BigDecimal depositBalance, int freezeNewLeads) {
        V3Entities.WarehouseDispatchExt ext = whExtMapper.selectById(warehouseId);
        if (ext == null) {
            ext = new V3Entities.WarehouseDispatchExt();
            ext.setWarehouseId(warehouseId);
            ext.setTenantId(1L);
            ext.setProjectId(3L);
            ext.setDepositBalance(depositBalance);
            ext.setTierGrade(tierGrade);
            ext.setServiceScore(serviceScore);
            ext.setDispatchWeight(dispatchWeight);
            ext.setFreezeNewLeads(freezeNewLeads);
            ext.setErpPassed4gates(1);
            ext.setUpdatedAt(LocalDateTime.now());
            whExtMapper.insert(ext);
        }
    }

    private void ensureCredential(String identityType, Long identityId, String username, String bcryptHash) {
        Long cnt = credentialMapper.selectCount(new LambdaQueryWrapper<MktCredential>()
                .eq(MktCredential::getIdentityType, identityType)
                .eq(MktCredential::getUsername, username));
        if (cnt == null || cnt == 0) {
            MktCredential c = new MktCredential();
            c.setTenantId(1L);
            c.setIdentityType(identityType);
            c.setIdentityId(identityId);
            c.setUsername(username);
            c.setPasswordHash(bcryptHash);
            c.setStatus(1);
            c.setAgreedAt(LocalDateTime.now());
            credentialMapper.insert(c);
        }
    }
}
