package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.setting.BizSettings;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktPublicSeaMeta;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktPublicSeaMetaMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** All referral channels resolve the partner on the server and share attribution checks. */
@Service
@RequiredArgsConstructor
public class MktReferralService {
    private static final Set<String> INTERNAL_EXCLUSIVE_SEA_SOURCES = Set.of(
            "CALC_HOT", "FEIYU_AD", "AMAP_POI", "CHANMAMA", "TUNGEE_JOB");
    private static final Set<String> PROTECTED_SEA_STATUSES = Set.of(
            "CLAIMED_ADMIN", "CLAIMED_WH", "FEED_WH", "SIGNED");

    private final CustomerMapper customers;
    private final MktPromoterMapper promoters;
    private final MktLockService locks;
    private final BizSettings settings;
    private final MktAuditService audit;
    private final MktCustomerAssignmentService assignment;
    private final MktCustomerIntakeGuard intakeGuard;
    private final MktCustomerProgressService progress;

    /** 非构造注入以保持存量单测兼容；生产态由 Spring 自动装配，拦截外部伙伴截胡内部公海保护单。 */
    @Autowired(required = false)
    private MktPublicSeaMetaMapper seaMetas;

    /** V3.0 物理隔离守卫：开启后拒绝在云仓招商入口混报自有物业厂房租赁(serviceType=4)。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v3.strict-cloud-isolation:false}")
    @lombok.Setter
    private boolean strictCloudIsolation;

    /** Enable after both client forms have been released. Existing clients may omit the code during rollout. */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.require-referral-credit-code:false}")
    @lombok.Setter
    private boolean requireReferralCreditCode;

    /** V3.0 防飞单互斥与带看防撞持久化服务（可选注入保持存量构造器单测兼容）。 */
    @Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService v3PersistenceService;

    /** V3.1 真实岗位轨道查询（防止前端伪造 staffTrack 绕过 SYSTEM_LEAD 拦截）。 */
    @Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.v3.persistence.V3Mappers.PromoterTrackExtMapper trackExtMapper;

    /** 一次填报同步写入报价需求并触发评估（可选注入保持存量构造器单测兼容）。 */
    @Autowired(required = false)
    @lombok.Setter
    private com.zhyq.park.marketing.quote.QuoteIntakeService quoteIntakeService;

    void setSeaMetas(MktPublicSeaMetaMapper seaMetas) {
        this.seaMetas = seaMetas;
    }

    /**
     * V3.0 第六章 6.1 & 第十二章 12.2 源头建档防撞与 SYSTEM_LEAD 基因锁硬校验：
     * 1. 外接投流/系统商机(SYSTEM_LEAD)永久打标保护，严禁外部 P1~P4 报备截胡；
     * 2. 内部自聘员工手机号/身份证/设备指纹（含离职180天内）严禁注册或代报外部单；
     * 3. 超 90 天锁客期未签约退回公海后，原推荐人受 30 天冷却锁限制不可原地重报刷锁期。
     */
    public void assertV3SourceGeneAndCooldownSafe(
            String staffTrack, String leadSourceType, String promoterPhone,
            String idCardHash, String deviceFingerprint, LocalDateTime expiredReleaseTime) {
        boolean isExternalP = !"DIRECT_D".equalsIgnoreCase(staffTrack) && !"DIRECT_M".equalsIgnoreCase(staffTrack);
        if (isExternalP && MktPublicSeaService.directOnly(leadSourceType)) {
            throw new BizException(403, "防飞单红线拦截：平台投流/外接系统商机(SYSTEM_LEAD)受永久基因锁保护，严禁外部合作序列报备截胡");
        }
        if (isExternalP && v3PersistenceService != null) {
            v3PersistenceService.assertExternalRegistrationNotInternalMutex(promoterPhone, idCardHash, deviceFingerprint);
        }
        if (expiredReleaseTime != null && expiredReleaseTime.plusDays(30).isAfter(LocalDateTime.now())) {
            throw new BizException(409, "锁客冷却拦截：该客户超90天未签释放公海未满30天冷却期，原报备人暂不可重复抢锁");
        }
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Map<String,Object> create(Long promoterId, Map<String,Object> body) {
        return createInternal(promoterId, null, body);
    }

    /** Admin controller has already checked this project's tenant and the operator's permission. */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Map<String,Object> createForProject(Long promoterId, Long projectId, Map<String,Object> body) {
        return createInternal(promoterId, projectId, body);
    }

    static void checkDailyLimit(CustomerMapper customers, BizSettings settings, Long promoterId) {
        int cap = Math.min(20, settings.getInt("marketing", "daily_referral_cap", 20));
        if (customers.countReferralsSince(promoterId, LocalDate.now().atStartOfDay()) >= cap)
            throw new BizException(429, "今日推荐已达上限 " + cap + " 个");
    }

    private Map<String,Object> createInternal(Long promoterId, Long projectId, Map<String,Object> body) {
        MktPromoter me = promoters.selectForUpdate(promoterId);
        if (me == null || !Integer.valueOf(1).equals(me.getStatus())) throw new BizException(403, "伙伴不存在或状态异常，不能推荐客户");
        if (projectId != null && me.getProjectId() != null && !projectId.equals(me.getProjectId())) throw new BizException(403, "不能跨园区指定推荐伙伴");
        Long effectiveProject = projectId == null ? me.getProjectId() : projectId;
        String name = text(body, "name", 100, "客户名称");
        if (name == null) throw new BizException(400, "客户名称必填");
        String phone = text(body, "phone", 32, "联系手机");
        String creditCode = MktCustomerCreditCode.normalize(body.get("creditCode"));
        if (phone != null && !phone.matches("^1\\d{10}$")) throw new BizException(400, "请填写正确的 11 位手机号，或留空");
        if (phone != null && phone.equals(me.getPhone())) throw new BizException(400, "不能自我推荐");
        String resolvedStaffTrack = "EXT_P";
        if (trackExtMapper != null) {
            var ext = trackExtMapper.selectById(me.getId());
            if (ext != null && StringUtils.hasText(ext.getStaffTrack())) {
                resolvedStaffTrack = "INT_D".equals(ext.getStaffTrack()) ? "DIRECT_D"
                        : ("INT_M".equals(ext.getStaffTrack()) ? "DIRECT_M" : ext.getStaffTrack());
            }
        }
        assertV3SourceGeneAndCooldownSafe(
                resolvedStaffTrack,
                body.get("leadSourceType") == null ? "SELF" : String.valueOf(body.get("leadSourceType")),
                me.getPhone(),
                body.get("idCardHash") == null ? null : String.valueOf(body.get("idCardHash")),
                body.get("deviceFingerprint") == null ? null : String.valueOf(body.get("deviceFingerprint")),
                null
        );
        checkDailyLimit(customers, settings, promoterId);
        Long tenantId = me.getTenantId() == null ? com.zhyq.park.common.config.MyMetaObjectHandler.DEFAULT_TENANT_ID : me.getTenantId();
        intakeGuard.lock(tenantId);
        Customer existingByName = null;
        if (customers.selectCount(new LambdaQueryWrapper<Customer>().eq(Customer::getTenantId, tenantId).eq(Customer::getName, name)) > 0) {
            existingByName = customers.selectOne(new LambdaQueryWrapper<Customer>()
                    .eq(Customer::getTenantId, tenantId).eq(Customer::getName, name).last("limit 1"));
            if (existingByName == null || !isReclaimablePublicCustomer(existingByName)) {
                throw new BizException(409, "该客户已在系统中(已被推荐)");
            }
        }
        Customer existingByPhone = null;
        if (phone != null && customers.selectCount(new LambdaQueryWrapper<Customer>()
                .eq(Customer::getTenantId, tenantId).eq(Customer::getPhone, phone)) > 0) {
            existingByPhone = customers.selectOne(new LambdaQueryWrapper<Customer>()
                    .eq(Customer::getTenantId, tenantId).eq(Customer::getPhone, phone).last("limit 1"));
            if (existingByPhone == null || !isReclaimablePublicCustomer(existingByPhone)) {
                throw new BizException(409, "该客户已在系统中(已被推荐)");
            }
        }
        if (existingByName != null && existingByPhone != null && !java.util.Objects.equals(existingByName.getId(), existingByPhone.getId())) {
            throw new BizException(409, "该客户已在系统中(已被推荐)");
        }
        Customer existing = existingByName != null ? existingByName : existingByPhone;
        if (creditCode != null) {
            var ids = customers.findActiveByCreditCode(tenantId, creditCode);
            if (ids.size() > 1 || (!ids.isEmpty() && (existing == null || !ids.get(0).equals(existing.getId())))) {
                throw new BizException(409, "该企业已在系统中，请由园区核对现有客户档案");
            }
            if (existing != null) {
                var meta = seaMetas == null ? null : seaMetas.selectById(existing.getId());
                String stored = existing.getCreditCode();
                String imported = meta == null ? null : MktCustomerCreditCode.validOrNull(meta.getCreditCode());
                if ((stored != null && !creditCode.equals(stored)) || (imported != null && !creditCode.equals(imported))) {
                    throw new BizException(409, "客户信息与现有企业档案不一致，请由园区核对");
                }
            }
        }

        String contact = text(body, "contact", 100, "联系人");
        String brandName = text(body, "brandName", 100, "品牌名称");
        String industry = text(body, "industry", 100, "行业");
        String demand = text(body, "demand", 200, "需求");
        String remark = text(body, "remark", 1000, "备注");
        String requirements = MktReferralRequirements.normalize(body.get("requirements"));
        Object rawType = body.get("serviceType");
        int type;
        try { type = rawType == null ? 2 : Integer.parseInt(rawType.toString()); }
        catch (NumberFormatException e) { throw new BizException(400, "需求类型不正确"); }
        if (type < 1 || type > 4) throw new BizException(400, "需求类型不正确");
        if (type != 4 && requireReferralCreditCode && (creditCode == null || phone == null)) {
            throw new BizException(400, "云仓客户报备须填写联系手机和统一社会信用代码");
        }
        if (strictCloudIsolation && type == 4) {
            throw new BizException(400, "业务物理隔离拦截：全国云仓供应链系统与自有厂房物业租赁100%物理隔离，请走物业招商通道");
        }
        Long wid = null;
        Object rawWarehouse = body.get("warehouseId");
        if (rawWarehouse != null && StringUtils.hasText(rawWarehouse.toString())) {
            try { wid = Long.valueOf(rawWarehouse.toString()); }
            catch (NumberFormatException e) { throw new BizException(400, "意向云仓不正确"); }
            if (type == 4) throw new BizException(400, "园区入驻需求不选择云仓");
            var warehouse = assignment.requireAvailableWarehouse(wid, effectiveProject);
            Long warehouseTenant = warehouse.getTenantId() == null
                    ? com.zhyq.park.common.config.MyMetaObjectHandler.DEFAULT_TENANT_ID : warehouse.getTenantId();
            if (!tenantId.equals(warehouseTenant)) throw new BizException(403, "意向云仓与推荐伙伴不属于同一运营主体");
        }

        if (existing != null) {
            assignment.assertNoActiveContracts(existing.getId());
            var lock = locks.prelock(existing.getId(), promoterId);
            LambdaUpdateWrapper<Customer> reclaimUpdate = new LambdaUpdateWrapper<Customer>()
                    .eq(Customer::getId, existing.getId())
                    .set(Customer::getStatus, 1)
                    .set(Customer::getServiceType, type)
                    .set(Customer::getBizLine, type == 4 ? 1 : 2)
                    .set(Customer::getAttributionNote, "公海重报接管，伙伴 " + me.getInviteCode())
                    .set(phone != null, Customer::getPhone, phone)
                    .set(creditCode != null, Customer::getCreditCode, creditCode)
                    .set(contact != null, Customer::getContact, contact)
                    .set(brandName != null, Customer::getBrandName, brandName)
                    .set(industry != null, Customer::getIndustry, industry)
                    .set(demand != null, Customer::getDemandArea, demand)
                    .set(remark != null, Customer::getRemark, remark)
                    .set(remark != null, Customer::getIntakeRemark, remark)
                    .set(body.get("requirements") != null, Customer::getFulfillmentRequirements, requirements)
                    .set(wid != null, Customer::getIntendedWarehouseId, wid);
            customers.update(null, reclaimUpdate);
            saveInlineQuoteRequirements(existing.getId(), tenantId, existing.getProjectId() != null ? existing.getProjectId() : effectiveProject, promoterId, body);
            audit.log("referral.reclaim", "customer", existing.getId(), "公海客户重报接管，伙伴 " + promoterId);
            Map<String, Object> reclaimed = new HashMap<>();
            reclaimed.put("customerId", existing.getId());
            reclaimed.put("lockStatus", lock.getStatus());
            reclaimed.put("lockUntil", lock.getLockUntil());
            reclaimed.put("prelockUntil", lock.getLockUntil());
            return reclaimed;
        }

        Customer c = new Customer();
        c.setTenantId(tenantId); c.setProjectId(effectiveProject);
        c.setName(name); c.setPhone(phone); c.setContact(contact);
        c.setCreditCode(creditCode);
        c.setBrandName(brandName);
        c.setIndustry(industry);
        c.setDemandArea(demand);
        c.setRemark(remark);
        c.setIntakeRemark(c.getRemark());
        c.setFulfillmentRequirements(requirements);
        c.setServiceType(type); c.setBizLine(type == 4 ? 1 : 2);
        if (wid != null) {
            c.setIntendedWarehouseId(wid);
        }
        c.setWarehouseAssignmentStatus(MktCustomerAssignmentService.UNASSIGNED);
        c.setReferrerId(promoterId); c.setStatus(1); c.setOwner("待分配");
        c.setAttributionNote("客户推荐，伙伴 " + me.getInviteCode());
        try { customers.insert(c); }
        catch (DuplicateKeyException e) { throw new BizException(409, "该客户已在系统中(已被推荐)"); }
        progress.created(c.getId());
        var lock = locks.prelock(c.getId(), promoterId);
        saveInlineQuoteRequirements(c.getId(), tenantId, effectiveProject, promoterId, body);
        audit.log("referral.create", "customer", c.getId(), "客户推荐，伙伴 " + promoterId);
        Map<String,Object> result = new HashMap<>();
        result.put("customerId", c.getId()); result.put("lockStatus", lock.getStatus());
        result.put("lockUntil", lock.getLockUntil());
        // Old published clients still render this field while the miniapp update is reviewed.
        result.put("prelockUntil", lock.getLockUntil());
        return result;
    }

    private boolean isReclaimablePublicCustomer(Customer c) {
        if (c.getReferrerId() != null || Integer.valueOf(2).equals(c.getStatus())) {
            return false;
        }
        if (seaMetas != null && c.getId() != null) {
            MktPublicSeaMeta meta = seaMetas.selectById(c.getId());
            if (meta != null) {
                if ((meta.getClaimStatus() != null && PROTECTED_SEA_STATUSES.contains(meta.getClaimStatus()))
                        || (meta.getVisitProtectedUntil() != null && meta.getVisitProtectedUntil().isAfter(LocalDateTime.now()))) {
                    throw new BizException(409, "该客户正由园区内部专员或加盟云仓保护跟进中，不可外部重报接管");
                }
                if (MktPublicSeaService.directOnly(meta.getSeaSource()) || (meta.getSeaSource() != null && INTERNAL_EXCLUSIVE_SEA_SOURCES.contains(meta.getSeaSource()))) {
                    throw new BizException(409, "该客户属园区自投流/付费拓客专属公海线索，不可外部重报接管");
                }
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private void saveInlineQuoteRequirements(Long customerId, Long tenantId, Long projectId, Long promoterId, Map<String, Object> body) {
        if (quoteIntakeService == null || customerId == null || body == null) return;
        Object rawQuote = body.get("quoteRequirements");
        if (rawQuote instanceof Map<?, ?> map && !map.isEmpty()) {
            String subId = body.get("submissionId") instanceof String s ? s : null;
            quoteIntakeService.submitDirectFromReferral(customerId, tenantId, projectId, promoterId, subId, (Map<String, Object>) map);
        }
    }

    private static String text(Map<String,Object> body, String key, int max, String label) {
        return MktReferralRequirements.text(body.get(key), max, label);
    }
}
