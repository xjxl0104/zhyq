package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.event.DomainEvent;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.setting.BizSettings;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import java.util.Objects;
import com.zhyq.park.marketing.entity.MktCustomerLock;
import com.zhyq.park.marketing.entity.MktPosition;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktPublicSeaMeta;
import com.zhyq.park.marketing.mapper.MktCustomerLockMapper;
import com.zhyq.park.marketing.mapper.MktPositionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktPublicSeaMetaMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 伙伴报备后直接锁定 90 天；签约成交后归属长期有效。
 *
 * <p>并发:一个客户同一时刻只能有一把活锁,靠 crm_customer_lock.active_key 生成列 + 唯一键兜底,
 * 后到者撞 {@link DuplicateKeyException} 直接报「该客户已被报备」,不需要 Redis。
 * 上限按岗位 lock_cap；释放后原伙伴 lock_cooldown_days 内不可再锁同一客户。</p>
 */
@Service
@RequiredArgsConstructor
public class MktLockService {

    public static final int LS_PRELOCK = 1;
    public static final int LS_LOCKED = 2;
    public static final int LS_DEAL = 3;
    public static final int LS_RELEASED = 4;

    static final String MODULE = "marketing";
    private static final String BIZ_TYPE = "customer_lock";

    private final MktCustomerLockMapper lockMapper;
    private final MktPromoterMapper promoterMapper;
    private final MktPositionMapper positionMapper;
    private final BizSettings bizSettings;
    private final MktAuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final CustomerMapper customerMapper;
    private final MktCustomerAssignmentService assignmentService;
    private final MktCompetitionProtectionService protectionService;

    private static final Set<String> PROTECTED_SEA_STATUSES = Set.of("CLAIMED_ADMIN", "CLAIMED_WH", "FEED_WH", "SIGNED");
    private static final Set<String> EXCLUSIVE_SEA_SOURCES = Set.of("CALC_HOT", "FEIYU_AD", "AMAP_POI", "CHANMAMA", "TUNGEE_JOB");

    @Autowired(required = false)
    private MktPublicSeaMetaMapper seaMetas;

    void setSeaMetas(MktPublicSeaMetaMapper seaMetas) {
        this.seaMetas = seaMetas;
    }

    /** 校验内部公海保护态：内部专员/云仓在跟、15天保护期内或公司自投流线索，非超管禁止改挂给外部伙伴。 */
    public void assertNotInternalSeaProtected(Long customerId) {
        if (seaMetas == null || customerId == null) return;
        MktPublicSeaMeta meta = seaMetas.selectById(customerId);
        if (meta == null) return;
        if (MktPublicSeaService.directOnly(meta.getSeaSource())) {
            throw new BizException(403, "系统及广告线索仅限园区直营跟进，不可挂给外部伙伴");
        }
        if (isSuperAdmin()) return;
        if ((meta.getClaimStatus() != null && PROTECTED_SEA_STATUSES.contains(meta.getClaimStatus()))
                || (meta.getVisitProtectedUntil() != null && meta.getVisitProtectedUntil().isAfter(LocalDateTime.now()))) {
            throw new BizException(409, "该客户正由园区内部专员或加盟云仓保护跟进中，不可改挂外部推荐伙伴");
        }
        if (meta.getSeaSource() != null && EXCLUSIVE_SEA_SOURCES.contains(meta.getSeaSource())) {
            throw new BizException(409, "该客户属园区付费拓客/投流专属公海线索，不可挂给外部伙伴计佣");
        }
    }

    private static boolean isSuperAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE_admin".equals(a.getAuthority()));
    }

    /** 后台直接报备也要在同一伙伴的行锁内检查日限。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public MktCustomerLock prelockOnBehalf(Long customerId, Long promoterId) {
        if (promoterId == null || promoterMapper.selectForUpdate(promoterId) == null) {
            throw new BizException("请选择有效的推荐伙伴");
        }
        MktReferralService.checkDailyLimit(customerMapper, bizSettings, promoterId);
        return prelock(customerId, promoterId);
    }

    /** 兼容旧报备接口名称，直接锁定 90 天，不再创建预锁。 */
    @Transactional
    public MktCustomerLock prelock(Long customerId, Long promoterId) {
        Customer customer = requireCustomer(customerId);
        assertNotInternalSeaProtected(customerId);
        MktCustomerLock previous = displayLockOf(customerId);
        if (previous != null && Integer.valueOf(LS_DEAL).equals(previous.getStatus())) {
            throw new BizException("已成交客户归属长期有效，不能重新报备");
        }
        protectionService.assertUnprotected(customer.getTenantId(), customer.getName(), customer.getBrandName());
        assignmentService.assertNoActiveContracts(customerId);
        if (customer.getReferrerId() != null && !Objects.equals(customer.getReferrerId(), promoterId)) {
            throw new BizException("报备伙伴与客户归属不一致");
        }
        MktPromoter p = promoterMapper.selectForUpdate(promoterId);
        if (p == null || p.getStatus() == null || p.getStatus() != 1) {
            throw new BizException("伙伴状态异常,不能报备");
        }
        validatePromoter(customer, p);
        checkCap(p);
        checkCooldown(customerId, promoterId);
        if (customer.getReferrerId() == null) setReferrer(customer, promoterId);

        MktCustomerLock lock = new MktCustomerLock();
        lock.setCustomerId(customerId);
        lock.setPromoterId(promoterId);
        lock.setStatus(LS_LOCKED);
        lock.setLockUntil(LocalDateTime.now().plusDays(90));
        lock.setExtendedCount(0);
        lock.setProjectId(p.getProjectId());
        try {
            lockMapper.insert(lock);
        } catch (DuplicateKeyException dup) {
            throw new BizException("该客户已被报备");
        }
        publish(lock);
        auditService.log("lock.create", BIZ_TYPE, lock.getId(), "推荐后直接锁定 90 天");
        return lock;
    }

    /** 旧客户端不能通过确认接口重置锁定期限。 */
    @Transactional
    public void confirm(Long lockId, String confirmedBy) {
        throw new BizException("客户推荐后直接锁定 90 天，无需再次确认");
    }

    /** 锁定期限统一为 90 天，签约后自动长期有效，不再提供手工延期。 */
    @Transactional
    public void extend(Long lockId, String reason) {
        throw new BizException("客户统一锁定 90 天，签约成交后长期有效，无需手工延期");
    }

    /** 合同生效 → 已成交，伙伴归属长期有效。 */
    @Transactional
    public void markDeal(Long customerId) {
        markDeal(customerId, requireCustomer(customerId).getReferrerId());
    }

    /** 合同生效 → 已成交,可校验合同伙伴与锁客伙伴一致后再落状态。 */
    @Transactional
    public void markDeal(Long customerId, Long expectedPromoterId) {
        Customer customer = requireCustomer(customerId);
        if (expectedPromoterId != null && !Objects.equals(expectedPromoterId, customer.getReferrerId())) {
            throw new BizException("合同伙伴与客户归属不一致,不能成交");
        }
        MktCustomerLock active = activeLockOf(customerId);
        if (active == null) {
            MktCustomerLock last = displayLockOf(customerId);
            if (last != null && Integer.valueOf(LS_DEAL).equals(last.getStatus())) {
                if (!Objects.equals(last.getPromoterId(), expectedPromoterId)) throw new BizException("成交锁归属不一致");
                return;
            }
            if (expectedPromoterId == null) return;
            // 报备保护期结束后正式签约仍需明确展示合同的归属，而不是显示未锁定。
            MktCustomerLock deal = new MktCustomerLock();
            deal.setCustomerId(customerId); deal.setPromoterId(expectedPromoterId);
            deal.setStatus(LS_DEAL); deal.setExtendedCount(0); deal.setProjectId(customer.getProjectId());
            // 合同生效补建的归属记录不属于本日新报备。
            deal.setConfirmedAt(LocalDateTime.now());
            deal.setConfirmedBy(MktAuditService.currentOperator());
            lockMapper.insert(deal);
            auditService.log("lock.deal", BIZ_TYPE, deal.getId(), "合同生效确认归属");
            publish(deal);
            return;
        }
        if (!Objects.equals(expectedPromoterId, active.getPromoterId())) {
            throw new BizException("合同伙伴与锁客伙伴不一致,不能成交");
        }
        int updated = lockMapper.update(null, new LambdaUpdateWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getId, active.getId())
                .in(MktCustomerLock::getStatus, LS_PRELOCK, LS_LOCKED)
                .set(MktCustomerLock::getStatus, LS_DEAL)
                .set(MktCustomerLock::getPrelockUntil, null)
                .set(MktCustomerLock::getLockUntil, null));
        requireUpdated(updated, active.getId());
        auditService.log("lock.deal", BIZ_TYPE, active.getId(), "合同生效");
        active.setStatus(LS_DEAL);
        active.setPrelockUntil(null);
        active.setLockUntil(null);
        publish(active);
    }

    /** 合同关闭不改变已成交客户的长期归属。保留方法供旧合同关闭流程调用。 */
    @Transactional
    public void releaseDeal(Long customerId, String reason) {
        requireCustomer(customerId);
    }

    /** 释放(到期 / 客户拒绝 / 专员判无效 / 运营释放)→ 公海。 */
    @Transactional
    public void release(Long lockId, String reason, String releasedBy) {
        releaseInternal(lockId, reason, releasedBy, true);
    }

    private void releaseInternal(Long lockId, String reason, String releasedBy, boolean clearReferrer) {
        requireReason(reason);
        int updated = lockMapper.update(null, new LambdaUpdateWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getId, lockId)
                .in(MktCustomerLock::getStatus, LS_PRELOCK, LS_LOCKED)
                .set(MktCustomerLock::getStatus, LS_RELEASED)
                .set(MktCustomerLock::getReleasedReason, reason)
                .set(MktCustomerLock::getReleasedBy, releasedBy)
                .set(MktCustomerLock::getReleasedAt, LocalDateTime.now()));
        requireUpdated(updated, lockId);
        MktCustomerLock released = require(lockId);
        if (clearReferrer) {
            clearPublicSeaReferrerIfEligible(released);
        }
        auditService.log("lock.release", BIZ_TYPE, lockId, reason);
        publish(released);
    }

    /** 未成交客户转移给另一位伙伴，保留原锁定截止时间，不能通过转移无限续期。 */
    @Transactional
    public MktCustomerLock transfer(Long lockId, Long toPromoterId, String reason) {
        requireReason(reason);
        MktCustomerLock old = require(lockId);
        Customer customer = requireCustomer(old.getCustomerId());
        assignmentService.assertNoActiveContracts(old.getCustomerId());
        if (!Objects.equals(customer.getReferrerId(), old.getPromoterId())) throw new BizException("锁定与客户归属不一致，请先核对");
        if (Objects.equals(old.getPromoterId(), toPromoterId)) throw new BizException("请选择其他伙伴");
        assertNotInternalSeaProtected(old.getCustomerId());
        checkCooldown(old.getCustomerId(), toPromoterId);
        releaseInternal(lockId, "转移:" + reason, MktAuditService.currentOperator(), false);
        MktPromoter to = promoterMapper.selectForUpdate(toPromoterId);
        if (to == null || to.getStatus() == null || to.getStatus() != 1) {
            throw new BizException("目标伙伴状态异常");
        }
        validatePromoter(customer, to);
        checkCap(to);
        setReferrer(customer, toPromoterId);
        MktCustomerLock lock = new MktCustomerLock();
        lock.setCustomerId(old.getCustomerId());
        lock.setPromoterId(toPromoterId);
        lock.setStatus(LS_LOCKED);
        lock.setLockUntil(old.getLockUntil() == null
                ? LocalDateTime.now().plusDays(90) : old.getLockUntil());
        lock.setConfirmedBy(MktAuditService.currentOperator());
        lock.setConfirmedAt(LocalDateTime.now());
        lock.setExtendedCount(old.getExtendedCount());
        lock.setProjectId(old.getProjectId());
        lockMapper.insert(lock);
        auditService.log("lock.transfer", BIZ_TYPE, lock.getId(), reason, old.getPromoterId(), toPromoterId);
        publish(lock);
        return lock;
    }

    /** LockExpireJob:未成交的有效锁定到期释放；已成交客户永不自动释放。 */
    @Transactional
    public int expire(LocalDateTime now) {
        List<MktCustomerLock> due = lockMapper.selectList(new LambdaQueryWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getStatus, LS_LOCKED).le(MktCustomerLock::getLockUntil, now));
        int n = 0;
        for (MktCustomerLock l : due) {
            int updated = lockMapper.update(null, new LambdaUpdateWrapper<MktCustomerLock>()
                    .eq(MktCustomerLock::getId, l.getId())
                    .eq(MktCustomerLock::getStatus, LS_LOCKED)
                    .le(MktCustomerLock::getLockUntil, now)
                    .set(MktCustomerLock::getStatus, LS_RELEASED)
                    .set(MktCustomerLock::getReleasedReason, "锁定期满未成交")
                    .set(MktCustomerLock::getReleasedBy, "system")
                    .set(MktCustomerLock::getReleasedAt, now));
            if (updated == 1) {
                n++;
                MktCustomerLock released = require(l.getId());
                clearPublicSeaReferrerIfEligible(l.getCustomerId() != null ? l : released);
                publish(released);
            }
        }
        return n;
    }

    /** 锁释放回公海时:若客户未签约成交且无生效服务合同,清空其 referrer_id 以便其他伙伴重报接管。 */
    private void clearPublicSeaReferrerIfEligible(MktCustomerLock lock) {
        if (lock == null || lock.getCustomerId() == null) return;
        try {
            assignmentService.assertNoActiveContracts(lock.getCustomerId());
        } catch (BizException hasActiveContracts) {
            return;
        }
        customerMapper.update(null, new LambdaUpdateWrapper<Customer>()
                .eq(Customer::getId, lock.getCustomerId())
                .eq(lock.getPromoterId() != null, Customer::getReferrerId, lock.getPromoterId())
                .and(q -> q.isNull(Customer::getStatus).or().ne(Customer::getStatus, 2))
                .set(Customer::getReferrerId, null));
    }

    /** 到期前 N 天需要提醒的有效锁定。 */
    public List<MktCustomerLock> expiringWithin(LocalDateTime now, int days) {
        return lockMapper.selectList(new LambdaQueryWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getStatus, LS_LOCKED)
                .between(MktCustomerLock::getLockUntil, now, now.plusDays(days)));
    }

    public MktCustomerLock activeLockOf(Long customerId) {
        return lockMapper.selectOne(new LambdaQueryWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getCustomerId, customerId)
                .in(MktCustomerLock::getStatus, LS_PRELOCK, LS_LOCKED)
                .last("limit 1"));
    }

    /** 展示最新一条锁客历史，成交和释放状态不得退化为“未锁定”。 */
    public MktCustomerLock displayLockOf(Long customerId) {
        return lockMapper.selectOne(new LambdaQueryWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getCustomerId, customerId).orderByDesc(MktCustomerLock::getId).last("limit 1"));
    }

    private Customer requireCustomer(Long customerId) {
        Customer customer = customerMapper.selectForUpdate(customerId);
        if (customer == null) throw new BizException("客户不存在");
        return customer;
    }

    private void setReferrer(Customer customer, Long promoterId) {
        int updated = customerMapper.update(null, new LambdaUpdateWrapper<Customer>()
                .eq(Customer::getId, customer.getId()).eq(customer.getVersion() != null, Customer::getVersion, customer.getVersion())
                .set(Customer::getReferrerId, promoterId).setSql("version = version + 1"));
        if (updated != 1) throw new BizException("客户归属已变化，请刷新后重试");
    }

    private void validatePromoter(Customer customer, MktPromoter promoter) {
        if (customer.getProjectId() != null && promoter.getProjectId() != null && !customer.getProjectId().equals(promoter.getProjectId())) {
            throw new BizException("不能跨园区调整客户归属");
        }
        if (StringUtils.hasText(customer.getPhone()) && customer.getPhone().equals(promoter.getPhone())) {
            throw new BizException("不能将伙伴自己的业务绑定给该伙伴");
        }
    }

    // ---------------- 内部 ----------------

    private void checkCap(MktPromoter p) {
        MktPosition pos = positionMapper.selectOne(new LambdaQueryWrapper<MktPosition>()
                .eq(MktPosition::getCode, p.getPositionCode()).last("limit 1"));
        int cap = pos == null || pos.getLockCap() == null ? 50 : pos.getLockCap();
        Long used = lockMapper.selectCount(new LambdaQueryWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getPromoterId, p.getId())
                .in(MktCustomerLock::getStatus, LS_PRELOCK, LS_LOCKED));
        if (used != null && used >= cap) {
            throw new BizException(409, "已达岗位锁定上限 " + cap + " 个,请先释放或等到期");
        }
    }

    public void checkCooldown(Long customerId, Long promoterId) {
        int cooldown = Math.max(30, bizSettings.getInt(MODULE, "lock_cooldown_days", 30));
        Long recent = lockMapper.selectCount(new LambdaQueryWrapper<MktCustomerLock>()
                .eq(MktCustomerLock::getCustomerId, customerId)
                .eq(MktCustomerLock::getPromoterId, promoterId)
                .eq(MktCustomerLock::getStatus, LS_RELEASED)
                .gt(MktCustomerLock::getReleasedAt, LocalDateTime.now().minusDays(cooldown)));
        if (recent != null && recent > 0) {
            throw new BizException("该客户释放后 " + cooldown + " 天内不可再次报备");
        }
    }

    private MktCustomerLock require(Long id) {
        MktCustomerLock l = lockMapper.selectById(id);
        if (l == null) {
            throw new BizException("锁定记录不存在: " + id);
        }
        return l;
    }

    private void publish(MktCustomerLock l) {
        eventPublisher.publishEvent(new DomainEvent.CustomerLockChanged(
                l.getId(), l.getCustomerId(), l.getPromoterId(), l.getStatus(), LocalDateTime.now()));
    }

    private static void requireUpdated(int updated, Long id) {
        if (updated == 0) {
            throw new BizException("锁定 " + id + " 状态已变化,请刷新后重试");
        }
    }

    private static void requireReason(String reason) {
        if (!StringUtils.hasText(reason)) {
            throw new BizException("必须填写原因");
        }
    }
}
