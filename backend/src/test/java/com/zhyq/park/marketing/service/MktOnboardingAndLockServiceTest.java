package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.event.DomainEvent;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.setting.BizSettings;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktCustomerLock;
import com.zhyq.park.marketing.entity.MktPosition;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.entity.MktWarehouseOnboarding;
import com.zhyq.park.marketing.mapper.MktCustomerLockMapper;
import com.zhyq.park.marketing.mapper.MktPositionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktWarehouseMapper;
import com.zhyq.park.marketing.mapper.MktWarehouseOnboardingMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 云仓加盟状态机 + 锁客状态机:每条迁移合法/非法各一个 case。 */
class MktOnboardingAndLockServiceTest {

    @BeforeAll
    static void initMp() {
        MapperBuilderAssistant a = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(a, MktWarehouse.class);
        TableInfoHelper.initTableInfo(a, MktWarehouseOnboarding.class);
        TableInfoHelper.initTableInfo(a, MktCustomerLock.class);
        TableInfoHelper.initTableInfo(a, Customer.class);
    }

    @Nested
    @ExtendWith(MockitoExtension.class)
    class Onboarding {
        @Mock MktWarehouseMapper warehouseMapper;
        @Mock MktWarehouseOnboardingMapper stepMapper;
        @Mock MktAuditService auditService;
        @Mock WhPhoneClaimService phoneClaims;
        @InjectMocks MktWarehouseOnboardingService service;

        private MktWarehouse completeWarehouse() {
            MktWarehouse w = new MktWarehouse(); w.setId(7L); w.setName("杭州仓"); w.setPhone("13800000000");
            w.setContact("联系人"); w.setRegion("杭州"); w.setAddress("杭州园区"); w.setOrderMode("yunshan"); w.setErpStatus(0); return w;
        }

        @Test
        void applyCreatesFiveStepsAndMovesToQualifying() {
            MktWarehouse w = new MktWarehouse(); w.setCode("WH-1"); w.setName("杭州仓"); w.setFeeModel(""); w.setPhone("13800138000");
            when(warehouseMapper.insert(any(MktWarehouse.class))).thenAnswer(inv -> { w.setId(7L); return 1; });
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

            service.apply(w);
            org.mockito.InOrder claimOrder = org.mockito.Mockito.inOrder(phoneClaims, warehouseMapper);
            claimOrder.verify(phoneClaims).reserve("13800138000",null,null);
            claimOrder.verify(warehouseMapper).insert(w);

            assertThat(w.getJoinStatus()).isEqualTo(MktWarehouseOnboardingService.JS_QUALIFYING);
            assertThat(w.getFeeModel()).isNull();
            ArgumentCaptor<MktWarehouseOnboarding> cap = ArgumentCaptor.forClass(MktWarehouseOnboarding.class);
            verify(stepMapper, times(5)).insert(cap.capture());
            assertThat(cap.getAllValues()).extracting(MktWarehouseOnboarding::getStep).containsExactly(1, 2, 3, 4, 5);
            assertThat(cap.getAllValues().get(0).getStatus()).isEqualTo(2); // 申请步直接通过
            assertThat(cap.getAllValues().get(1).getStatus()).isEqualTo(1); // 资质审核进行中
            verify(auditService).logRequired(eq("warehouse.apply"), eq(w), eq("新增加盟云仓"), isNull(), any());
        }

        @Test
        void applyRequiresCodeAndName() {
            assertThatThrownBy(() -> service.apply(new MktWarehouse())).isInstanceOf(BizException.class);
        }

        @Test
        void passQualificationMovesToErpConnecting() {
            when(warehouseMapper.selectById(7L)).thenReturn(completeWarehouse());
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            service.passQualification(7L, 1);
            verify(auditService).log(eq("warehouse.qualify.pass"), any(), eq(7L), isNull());
            verify(stepMapper, times(2)).update(isNull(), any(Wrapper.class)); // 步骤2通过 + 步骤3开始
        }

        @Test void qualificationRejectsUnreviewedOrChangedVersion() {
            assertThatThrownBy(() -> service.passQualification(7L, null)).isInstanceOf(BizException.class);
            when(warehouseMapper.selectById(7L)).thenReturn(completeWarehouse());
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);
            assertThatThrownBy(() -> service.passQualification(7L, 1)).isInstanceOf(BizException.class).hasMessageContaining("资料或审核状态已变化");
            verify(stepMapper, never()).update(isNull(), any(Wrapper.class));
            verify(auditService, never()).log(eq("warehouse.qualify.pass"), any(), any(), any());
        }

        @Test
        void rejectQualificationNeedsReason() {
            assertThatThrownBy(() -> service.rejectQualification(7L, null)).isInstanceOf(BizException.class);
        }

        @Test
        void yunshanOrdersFromWrongStateThrows() {
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);
            assertThatThrownBy(() -> service.useYunshanOrders(7L)).isInstanceOf(BizException.class);
        }

        @Test
        void yunshanOrdersMovesToPendingAgreement() {
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            service.useYunshanOrders(7L);
            verify(auditService).log(eq("warehouse.orders.yunshan"), any(), eq(7L), any());
        }

        @Test
        void onlineWarehouseCanSwitchToManualWithoutDiscardingErpConnection() {
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(0, 1);
            service.useYunshanOrders(7L);
            verify(auditService).log(eq("warehouse.orders.yunshan.switch"), any(), eq(7L), any());
            verify(stepMapper, never()).update(isNull(), any(Wrapper.class));
            ArgumentCaptor<Wrapper> updates = ArgumentCaptor.forClass(Wrapper.class);
            verify(warehouseMapper, times(2)).update(isNull(), updates.capture());
            String operationalSet = ((LambdaUpdateWrapper<?>) updates.getAllValues().get(1)).getSqlSet();
            assertThat(operationalSet).contains("order_mode").doesNotContain("erp_status", "join_status");
        }

        @Test
        void onlineWarehouseMustConnectErpBeforeSwitchingToIt() {
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(0, 0);
            MktWarehouse w = completeWarehouse(); w.setJoinStatus(5); w.setErpStatus(3);
            when(warehouseMapper.selectById(7L)).thenReturn(w);
            assertThatThrownBy(() -> service.selectErpOrders(7L)).isInstanceOf(BizException.class)
                    .hasMessageContaining("正式连接");
        }

        @Test
        void connectedOnlineWarehouseCanSwitchToErp() {
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(0, 1);
            service.selectErpOrders(7L);
            verify(auditService).log(eq("warehouse.orders.erp.switch"), any(), eq(7L), any());
        }

        @Test
        void signAgreementRequiresFileAndGoesOnline() {
            assertThatThrownBy(() -> service.signAgreement(7L, "")).isInstanceOf(BizException.class);
            when(warehouseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            when(warehouseMapper.selectById(7L)).thenReturn(completeWarehouse());
            service.signAgreement(7L, "file:1");
            verify(auditService).log(eq("warehouse.online"), any(), eq(7L), any());
        }

        @Test void operatorCannotPretendErpIsConnected() {
            assertThatThrownBy(() -> service.markErpConnected(7L, "ops")).isInstanceOf(BizException.class).hasMessageContaining("不能人工标记");
            verify(warehouseMapper, never()).update(isNull(), any(Wrapper.class));
        }

        @Test
        void resumeRequiresErpConnected() {
            MktWarehouse w = new MktWarehouse(); w.setId(7L); w.setJoinStatus(6); w.setErpStatus(3);
            when(warehouseMapper.selectById(7L)).thenReturn(w);
            assertThatThrownBy(() -> service.resume(7L)).isInstanceOf(BizException.class).hasMessageContaining("ERP");
        }

        @Test
        void pauseAndExitNeedReason() {
            assertThatThrownBy(() -> service.pause(7L, "")).isInstanceOf(BizException.class);
            assertThatThrownBy(() -> service.exit(7L, null)).isInstanceOf(BizException.class);
        }

        @Test
        void canAcceptCustomersOnlyWhenOnlineAndConnected() {
            MktWarehouse w = new MktWarehouse(); w.setJoinStatus(5); w.setErpStatus(2);
            assertThat(service.canAcceptCustomers(w)).isTrue();
            w.setErpStatus(0);
            assertThat(service.canAcceptCustomers(w)).isFalse();
            w.setOrderMode("yunshan");
            assertThat(service.canAcceptCustomers(w)).isTrue();
            w.setErpStatus(2); w.setJoinStatus(6);
            assertThat(service.canAcceptCustomers(w)).isFalse();
        }
    }

    @Nested
    @ExtendWith(MockitoExtension.class)
    class Lock {
        @Mock MktCustomerLockMapper lockMapper;
        @Mock MktPromoterMapper promoterMapper;
        @Mock MktPositionMapper positionMapper;
        @Mock BizSettings bizSettings;
        @Mock MktAuditService auditService;
        @Mock ApplicationEventPublisher eventPublisher;
        @Mock CustomerMapper customerMapper;
        @Mock MktCustomerAssignmentService assignmentService;
        @Mock MktCompetitionProtectionService protectionService;
        @InjectMocks MktLockService service;

        @BeforeEach
        void customerFixture() {
            Customer c = new Customer(); c.setId(5L); c.setReferrerId(9L);
            lenient().when(customerMapper.selectForUpdate(5L)).thenReturn(c);
        }

        @Test void adminCannotBypassDailyCap() {
            when(promoterMapper.selectForUpdate(9L)).thenReturn(normalPromoter());
            when(bizSettings.getInt("marketing", "daily_referral_cap", 20)).thenReturn(20);
            when(customerMapper.countReferralsSince(eq(9L), any())).thenReturn(20L);
            assertThatThrownBy(() -> service.prelockOnBehalf(5L, 9L))
                    .isInstanceOf(BizException.class).hasMessageContaining("20");
            org.mockito.Mockito.verifyNoInteractions(lockMapper);
        }

        @Test void transferCannotBypassThirtyDayCooldown() {
            MktCustomerLock old = new MktCustomerLock();
            old.setId(21L); old.setCustomerId(5L); old.setPromoterId(9L);
            old.setStatus(MktLockService.LS_LOCKED);
            when(lockMapper.selectById(21L)).thenReturn(old);
            when(bizSettings.getInt("marketing", "lock_cooldown_days", 30)).thenReturn(1);
            when(lockMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
            assertThatThrownBy(() -> service.transfer(21L, 12L, "转移归属"))
                    .isInstanceOf(BizException.class).hasMessageContaining("30 天");
            verify(lockMapper, never()).insert(any(MktCustomerLock.class));
        }

        @Test void existingReferrerDoesNotBypassSystemSourceProtection() {
            var metas = org.mockito.Mockito.mock(com.zhyq.park.marketing.mapper.MktPublicSeaMetaMapper.class);
            service.setSeaMetas(metas);
            var meta = new com.zhyq.park.marketing.entity.MktPublicSeaMeta();
            when(metas.selectById(5L)).thenReturn(meta);
            for (String source : java.util.List.of("SYSTEM_LEAD", " feiyu_ad ", "PUBLIC_SEA_AD")) {
                meta.setSeaSource(source);
                assertThatThrownBy(() -> service.prelock(5L, 9L))
                        .isInstanceOf(BizException.class).hasMessageContaining("直营");
            }
            org.mockito.Mockito.verifyNoInteractions(lockMapper);
        }

        private MktPromoter normalPromoter() {
            MktPromoter p = new MktPromoter(); p.setId(9L); p.setStatus(1); p.setPositionCode("P1");
            return p;
        }

        private void capOf(int cap, long used) {
            MktPosition pos = new MktPosition(); pos.setCode("P1"); pos.setLockCap(cap);
            lenient().when(positionMapper.selectOne(any(Wrapper.class))).thenReturn(pos);
            lenient().when(lockMapper.selectCount(any(Wrapper.class))).thenReturn(used);
        }

        @Test
        void referralDirectlyLocksForNinetyDays() {
            when(promoterMapper.selectForUpdate(9L)).thenReturn(normalPromoter());
            capOf(50, 0L);
            when(bizSettings.getInt(eq("marketing"), eq("lock_cooldown_days"), anyInt())).thenReturn(30);
            LocalDateTime before = LocalDateTime.now();

            MktCustomerLock lock = service.prelock(5L, 9L);

            assertThat(lock.getStatus()).isEqualTo(MktLockService.LS_LOCKED);
            assertThat(lock.getPrelockUntil()).isNull();
            assertThat(lock.getLockUntil()).isBetween(before.plusDays(90), LocalDateTime.now().plusDays(90));
            verify(lockMapper).insert(lock);
            verify(eventPublisher).publishEvent(any(DomainEvent.CustomerLockChanged.class));
        }

        @Test
        void prelockRejectsFrozenPromoter() {
            MktPromoter p = normalPromoter(); p.setStatus(2);
            when(promoterMapper.selectForUpdate(9L)).thenReturn(p);
            assertThatThrownBy(() -> service.prelock(5L, 9L)).isInstanceOf(BizException.class);
        }

        @Test
        void prelockRejectsWhenCapReached() {
            when(promoterMapper.selectForUpdate(9L)).thenReturn(normalPromoter());
            capOf(50, 50L);
            assertThatThrownBy(() -> service.prelock(5L, 9L)).isInstanceOf(BizException.class).hasMessageContaining("上限");
        }

        @Test
        void prelockTranslatesDuplicateKeyIntoAlreadyReported() {
            when(promoterMapper.selectForUpdate(9L)).thenReturn(normalPromoter());
            capOf(50, 0L);
            when(bizSettings.getInt(eq("marketing"), eq("lock_cooldown_days"), anyInt())).thenReturn(30);
            when(lockMapper.insert(any(MktCustomerLock.class))).thenThrow(new DuplicateKeyException("uk_lock_active"));

            assertThatThrownBy(() -> service.prelock(5L, 9L)).isInstanceOf(BizException.class).hasMessageContaining("已被报备");
        }

        @Test
        void legacyConfirmationCannotResetLockDeadline() {
            assertThatThrownBy(() -> service.confirm(1L, "专员甲"))
                    .isInstanceOf(BizException.class).hasMessageContaining("无需再次确认");
            verify(lockMapper, never()).update(isNull(), any(Wrapper.class));
        }

        @Test
        void closingLastContractDoesNotReleasePermanentAttribution() {
            service.releaseDeal(5L, "合同终止");
            verify(lockMapper, never()).update(isNull(), any(Wrapper.class));
            verify(eventPublisher, never()).publishEvent(any(DomainEvent.CustomerLockChanged.class));
        }

        @Test
        void permanentDealCannotBeReportedAgain() {
            MktCustomerLock deal = new MktCustomerLock(); deal.setId(1L); deal.setStatus(3); deal.setPromoterId(9L);
            when(lockMapper.selectOne(any(Wrapper.class))).thenReturn(deal);
            assertThatThrownBy(() -> service.prelock(5L, 9L))
                    .isInstanceOf(BizException.class).hasMessageContaining("长期有效");
            verify(lockMapper, never()).insert(any(MktCustomerLock.class));
        }

        @Test
        void legacyExtensionCannotBypassThreeMonthPolicy() {
            assertThatThrownBy(() -> service.extend(1L, "近 60 天有方案"))
                    .isInstanceOf(BizException.class).hasMessageContaining("无需手工延期");
            verify(lockMapper, never()).update(isNull(), any(Wrapper.class));
        }

        @Test
        void releaseNeedsReason() {
            assertThatThrownBy(() -> service.release(1L, "", "ops")).isInstanceOf(BizException.class);
        }

        @Test
        void markDealCreatesHistoryForFormallySignedCustomerWithoutActiveLock() {
            when(lockMapper.selectOne(any(Wrapper.class))).thenReturn(null);
            service.markDeal(5L);
            verify(lockMapper, never()).update(isNull(), any(Wrapper.class));
            ArgumentCaptor<MktCustomerLock> deal = ArgumentCaptor.forClass(MktCustomerLock.class);
            verify(lockMapper).insert(deal.capture());
            assertThat(deal.getValue().getStatus()).isEqualTo(MktLockService.LS_DEAL);
            assertThat(deal.getValue().getPromoterId()).isEqualTo(9L);
        }

        @Test
        void markDealRejectsContractPartnerDifferentFromLockedPartner() {
            MktCustomerLock active = new MktCustomerLock();
            active.setId(1L); active.setCustomerId(5L); active.setPromoterId(9L); active.setStatus(2);
            assertThatThrownBy(() -> service.markDeal(5L, 8L))
                    .isInstanceOf(BizException.class).hasMessageContaining("不一致");
            verify(lockMapper, never()).update(isNull(), any(Wrapper.class));
        }

        @Test
        void expireReleasesDueLocks() {
            MktCustomerLock a = new MktCustomerLock(); a.setId(1L); a.setCustomerId(5L); a.setPromoterId(9L); a.setStatus(2);
            MktCustomerLock b = new MktCustomerLock(); b.setId(2L); b.setCustomerId(6L); b.setPromoterId(9L); b.setStatus(2);
            when(lockMapper.selectList(any(Wrapper.class))).thenReturn(List.of(a, b));
            when(lockMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            when(lockMapper.selectById(1L)).thenReturn(a);
            when(lockMapper.selectById(2L)).thenReturn(b);

            int n = service.expire(LocalDateTime.now());

            assertThat(n).isEqualTo(2);
            verify(customerMapper, times(2)).update(isNull(), any(Wrapper.class));
            verify(eventPublisher, times(2)).publishEvent(any(DomainEvent.CustomerLockChanged.class));
        }

        @Test
        void releaseClearsCustomerReferrerToPublicSeaAndEnforcesCooldownOnlyOnFormerPartner() {
            MktCustomerLock active = new MktCustomerLock();
            active.setId(7L); active.setCustomerId(5L); active.setPromoterId(9L); active.setStatus(MktLockService.LS_LOCKED);
            when(lockMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            when(lockMapper.selectById(7L)).thenReturn(active);

            service.release(7L, "跟进超时释放公海", "ops");

            ArgumentCaptor<Wrapper> custCap = ArgumentCaptor.forClass(Wrapper.class);
            verify(customerMapper).update(isNull(), custCap.capture());
            assertThat(((LambdaUpdateWrapper<?>) custCap.getValue()).getSqlSet()).contains("referrer_id=");

            // 释放后 customer.referrerId 已清空为 null:原伙伴(9L) 30 天冷却期内重报被拒绝,其他伙伴(12L)可接管锁定90 天
            Customer publicCustomer = new Customer(); publicCustomer.setId(5L); publicCustomer.setReferrerId(null); publicCustomer.setStatus(1);
            when(customerMapper.selectForUpdate(5L)).thenReturn(publicCustomer);
            when(customerMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
            when(promoterMapper.selectForUpdate(9L)).thenReturn(normalPromoter());
            MktPromoter other = new MktPromoter(); other.setId(12L); other.setStatus(1); other.setPositionCode("P1");
            when(promoterMapper.selectForUpdate(12L)).thenReturn(other);
            MktPosition pos = new MktPosition(); pos.setCode("P1"); pos.setLockCap(50);
            when(positionMapper.selectOne(any(Wrapper.class))).thenReturn(pos);
            when(bizSettings.getInt(eq("marketing"), eq("lock_cooldown_days"), anyInt())).thenReturn(30);

            // 模拟原伙伴 9L 有近期释放记录 -> checkCooldown 命中 > 0
            when(lockMapper.selectCount(any(Wrapper.class))).thenReturn(0L, 1L);
            assertThatThrownBy(() -> service.prelock(5L, 9L))
                    .isInstanceOf(BizException.class).hasMessageContaining("30 天内不可再次报备");

            // 模拟新伙伴 12L 无冷却记录 -> 成功接管并锁定90 天
            when(lockMapper.selectCount(any(Wrapper.class))).thenReturn(0L, 0L);
            MktCustomerLock reclaimed = service.prelock(5L, 12L);
            assertThat(reclaimed.getPromoterId()).isEqualTo(12L);
            assertThat(reclaimed.getStatus()).isEqualTo(MktLockService.LS_LOCKED);
            assertThat(reclaimed.getLockUntil()).isAfter(LocalDateTime.now().plusMonths(2));
        }
    }
}
