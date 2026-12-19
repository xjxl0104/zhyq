package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktCustomerLock;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktCustomerLockMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 全民营销 · 直营管理（直营经理 M1–M5 / 直营业务 D1–D5）与外部 P1–P4 强制归口绑定服务。
 *
 * <p>规则：
 * <ul>
 *   <li>直营经理等级 {@code M1–M5}（track = {@code INT_M}），直营业务等级 {@code D1–D5}（track = {@code INT_D}），当前均由后台管理员手动指定；</li>
 *   <li>每一位外部 {@code P1 / P2 / P3 / P4} 伙伴必须绑定一名在职直营管理人员（写入 {@code crm_promoter_track_ext.internal_owner_id}）；</li>
 *   <li>直营人员离职/停用前若名下仍有绑定的 P1–P4 伙伴，须指定接任直营管理人员一键移交，防止出现无归口伙伴。</li>
 * </ul></p>
 */
@Service
@RequiredArgsConstructor
public class MktDirectStaffService {

    public static final String TRACK_MANAGER = "INT_M";
    public static final String TRACK_SALES = "INT_D";
    public static final String TRACK_EXTERNAL = "EXT_P";
    public static final String TRACK_P0 = "P0_STAFF";

    public static final Set<String> MANAGER_GRADES = Set.of("M1", "M2", "M3", "M4", "M5");
    public static final Set<String> SALES_GRADES = Set.of("D1", "D2", "D3", "D4", "D5");
    public static final Set<String> P4_ALLOWED_OWNER_GRADES = Set.of("M1", "M2", "M3", "M4", "M5", "D3", "D4", "D5");
    public static final Set<String> EXTERNAL_P_CODES = Set.of("P1", "P2", "P3", "P4");

    public static boolean canOwnP4(String directGrade) {
        return directGrade != null && P4_ALLOWED_OWNER_GRADES.contains(directGrade.trim().toUpperCase(Locale.ROOT));
    }

    private final MktPromoterMapper promoterMapper;
    private final MktPromoterService promoterService;
    private final V3Mappers.PromoterTrackExtMapper trackExtMapper;
    private final V3Mappers.DirectGradeRuleMapper gradeRuleMapper;
    private final MktAuditService auditService;

    @Autowired(required = false)
    private V3Mappers.InternalDeviceMutexGuardMapper mutexGuardMapper;
    @Autowired(required = false)
    private V3Mappers.ContractV3ExtMapper contractV3ExtMapper;
    @Autowired(required = false)
    private CustomerMapper customerMapper;
    @Autowired(required = false)
    private MktCustomerLockMapper customerLockMapper;
    @Autowired(required = false)
    private SysUserMapper sysUserMapper;

    public record DirectStaffVO(
            Long promoterId,
            String name,
            String phone,
            String inviteCode,
            Integer status,
            String staffTrack,
            String trackLabel,
            String directGrade,
            String gradeLabel,
            String employmentStatus,
            String zhirenEmpNo,
            String remark,
            BigDecimal basePay,
            BigDecimal kpiBasePay,
            BigDecimal totalFixedPay,
            int boundCount,
            LocalDateTime updatedAt
    ) {}

    public record DirectOption(
            Long promoterId,
            String name,
            String phone,
            String staffTrack,
            String trackLabel,
            String directGrade,
            String label
    ) {}

    public record BoundPartnerVO(
            Long id,
            String name,
            String phone,
            String inviteCode,
            String positionCode,
            Integer status,
            Long internalOwnerId,
            String internalOwnerName,
            String internalOwnerGrade,
            LocalDateTime createTime
    ) {}

    public record PromoterDirectMeta(
            String staffTrack,
            String directGrade,
            Long internalOwnerId,
            String internalOwnerName,
            String internalOwnerGrade,
            String internalOwnerTrack
    ) {}

    public record CreateDirectStaffReq(
            Long existingPromoterId,
            String name,
            String phone,
            String directGrade,
            String zhirenEmpNo,
            String remark,
            Long projectId
    ) {}

    public static boolean isExternalPCode(String positionCode) {
        return positionCode != null && EXTERNAL_P_CODES.contains(positionCode.trim().toUpperCase(Locale.ROOT));
    }

    public static String normalizeDirectGrade(String rawGrade) {
        if (!StringUtils.hasText(rawGrade)) {
            throw new BizException("请选择直营等级（直营经理 M1–M5 或直营业务 D1–D5）");
        }
        String grade = rawGrade.trim().toUpperCase(Locale.ROOT);
        if (!MANAGER_GRADES.contains(grade) && !SALES_GRADES.contains(grade)) {
            throw new BizException("直营等级须为 M1–M5（直营经理）或 D1–D5（直营业务）");
        }
        return grade;
    }

    public static String trackForGrade(String grade) {
        return MANAGER_GRADES.contains(grade) ? TRACK_MANAGER : TRACK_SALES;
    }

    public static String trackLabel(String track) {
        if (TRACK_MANAGER.equals(track)) return "直营经理";
        if (TRACK_SALES.equals(track)) return "直营业务";
        if (TRACK_P0.equals(track)) return "驻仓客户经理";
        return "外部招商团队";
    }

    public List<V3Entities.DirectGradeRule> listGradeRules() {
        List<V3Entities.DirectGradeRule> rows = gradeRuleMapper.selectList(
                new LambdaQueryWrapper<V3Entities.DirectGradeRule>()
                        .orderByAsc(V3Entities.DirectGradeRule::getRoleType)
                        .orderByAsc(V3Entities.DirectGradeRule::getTierLevel));
        if (!rows.isEmpty()) {
            return rows;
        }
        return defaultGradeRules();
    }

    /** 查询全部直营管理人员（M1–M5 / D1–D5）及各自绑定的 P1–P4 伙伴数。 */
    public List<DirectStaffVO> listDirectStaff(String staffTrack, String directGrade, String keyword) {
        LambdaQueryWrapper<V3Entities.PromoterTrackExt> qw = new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                .in(V3Entities.PromoterTrackExt::getStaffTrack, List.of(TRACK_MANAGER, TRACK_SALES))
                .eq(StringUtils.hasText(staffTrack), V3Entities.PromoterTrackExt::getStaffTrack, staffTrack)
                .eq(StringUtils.hasText(directGrade), V3Entities.PromoterTrackExt::getDirectGrade, directGrade)
                .orderByAsc(V3Entities.PromoterTrackExt::getStaffTrack)
                .orderByAsc(V3Entities.PromoterTrackExt::getDirectGrade)
                .orderByDesc(V3Entities.PromoterTrackExt::getPromoterId);
        List<V3Entities.PromoterTrackExt> exts = trackExtMapper.selectList(qw);
        if (exts.isEmpty()) {
            return List.of();
        }
        List<Long> ids = exts.stream().map(V3Entities.PromoterTrackExt::getPromoterId).toList();
        Map<Long, MktPromoter> promoterMap = promoterMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(MktPromoter::getId, Function.identity(), (a, b) -> a));

        Map<String, V3Entities.DirectGradeRule> ruleMap = listGradeRules().stream()
                .collect(Collectors.toMap(V3Entities.DirectGradeRule::getGradeCode, Function.identity(), (a, b) -> a));

        // 统计每个直营管理名下绑定的有效 P1–P4 伙伴数
        Map<Long, Integer> boundCounts = countBoundPartnersByOwner(ids);

        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase(Locale.ROOT) : null;
        List<DirectStaffVO> result = new ArrayList<>();
        for (V3Entities.PromoterTrackExt ext : exts) {
            MktPromoter p = promoterMap.get(ext.getPromoterId());
            if (p == null) continue;
            if (kw != null) {
                String nm = p.getName() == null ? "" : p.getName().toLowerCase(Locale.ROOT);
                String ph = p.jsonPhone() == null ? "" : p.jsonPhone().toLowerCase(Locale.ROOT);
                String emp = ext.getZhirenEmpNo() == null ? "" : ext.getZhirenEmpNo().toLowerCase(Locale.ROOT);
                if (!nm.contains(kw) && !ph.contains(kw) && !emp.contains(kw)) continue;
            }
            V3Entities.DirectGradeRule rule = ext.getDirectGrade() == null ? null : ruleMap.get(ext.getDirectGrade());
            String tLabel = trackLabel(ext.getStaffTrack());
            String gLabel = tLabel + " " + (ext.getDirectGrade() == null ? "" : ext.getDirectGrade());
            result.add(new DirectStaffVO(
                    p.getId(), p.getName(), p.jsonPhone(), p.getInviteCode(), p.getStatus(),
                    ext.getStaffTrack(), tLabel, ext.getDirectGrade(), gLabel.trim(),
                    ext.getEmploymentStatus(), ext.getZhirenEmpNo(), p.getRemark(),
                    rule == null ? null : rule.getBasePay(),
                    rule == null ? null : rule.getKpiBasePay(),
                    rule == null ? null : rule.getTotalFixedPay(),
                    boundCounts.getOrDefault(p.getId(), 0),
                    ext.getUpdatedAt()
            ));
        }
        return result;
    }

    /** 供下拉选择的在职直营管理人员列表（用于 P1–P4 绑定）。 */
    public List<DirectOption> listActiveOptions() {
        List<V3Entities.PromoterTrackExt> exts = trackExtMapper.selectList(
                new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .in(V3Entities.PromoterTrackExt::getStaffTrack, List.of(TRACK_MANAGER, TRACK_SALES))
                        .eq(V3Entities.PromoterTrackExt::getEmploymentStatus, "ACTIVE")
                        .orderByDesc(V3Entities.PromoterTrackExt::getStaffTrack) // INT_M 在前, INT_D 在后
                        .orderByAsc(V3Entities.PromoterTrackExt::getDirectGrade)
                        .orderByAsc(V3Entities.PromoterTrackExt::getPromoterId));
        if (exts.isEmpty()) return List.of();
        List<Long> ids = exts.stream().map(V3Entities.PromoterTrackExt::getPromoterId).toList();
        Map<Long, MktPromoter> map = promoterMapper.selectBatchIds(ids).stream()
                .filter(p -> Integer.valueOf(MktPromoterService.ST_NORMAL).equals(p.getStatus()))
                .collect(Collectors.toMap(MktPromoter::getId, Function.identity(), (a, b) -> a));
        List<DirectOption> options = new ArrayList<>();
        for (V3Entities.PromoterTrackExt ext : exts) {
            MktPromoter p = map.get(ext.getPromoterId());
            if (p == null) continue;
            String tLabel = trackLabel(ext.getStaffTrack());
            String grade = ext.getDirectGrade() == null ? "" : ext.getDirectGrade();
            String label = String.format("[%s %s] %s%s", tLabel, grade,
                    p.getName() == null ? "#" + p.getId() : p.getName(),
                    p.jsonPhone() != null ? " (" + p.jsonPhone() + ")" : "");
            options.add(new DirectOption(p.getId(), p.getName(), p.jsonPhone(), ext.getStaffTrack(), tLabel, grade, label));
        }
        return options;
    }

    /** 后台管理员新增直营人员或将现有档案指定为直营经理(M1–M5) / 直营业务(D1–D5)。 */
    @Transactional
    public DirectStaffVO createOrDesignate(CreateDirectStaffReq req) {
        if (req == null) throw new BizException("请求不能为空");
        String grade = normalizeDirectGrade(req.directGrade());
        String track = trackForGrade(grade);
        MktPromoter promoter;
        if (req.existingPromoterId() != null) {
            promoter = promoterMapper.selectById(req.existingPromoterId());
            if (promoter == null) throw new BizException("指定的人员档案不存在: " + req.existingPromoterId());
            promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                    .eq(MktPromoter::getId, promoter.getId())
                    .set(MktPromoter::getPositionCode, grade)
                    .set(MktPromoter::getPositionSince, LocalDateTime.now())
                    .set(MktPromoter::getIsInternal, 1)
                    .set(StringUtils.hasText(req.remark()), MktPromoter::getRemark, req.remark()));
            promoter.setPositionCode(grade);
            promoter.setIsInternal(1);
        } else {
            if (!StringUtils.hasText(req.name())) throw new BizException("请填写直营人员姓名");
            MktPromoter p = new MktPromoter();
            p.setName(req.name().trim());
            p.setPhone(StringUtils.hasText(req.phone()) ? req.phone().trim() : null);
            p.setPositionCode(grade);
            p.setRemark(StringUtils.hasText(req.remark()) ? req.remark().trim() : trackLabel(track) + " " + grade);
            p.setProjectId(req.projectId());
            if (StringUtils.hasText(p.getPhone())) {
                promoter = promoterService.register(p, null, "direct");
            } else {
                promoter = promoterService.registerManaged(p, null);
            }
            promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                    .eq(MktPromoter::getId, promoter.getId())
                    .set(MktPromoter::getIsInternal, 1)
                    .set(MktPromoter::getPositionCode, grade));
            promoter.setIsInternal(1);
            promoter.setPositionCode(grade);
        }

        V3Entities.PromoterTrackExt existing = trackExtMapper.selectById(promoter.getId());
        V3Entities.PromoterTrackExt ext = existing == null ? new V3Entities.PromoterTrackExt() : existing;
        ext.setPromoterId(promoter.getId());
        ext.setTenantId(promoter.getTenantId() == null ? 1L : promoter.getTenantId());
        ext.setStaffTrack(track);
        ext.setDirectGrade(grade);
        ext.setInternalOwnerId(null); // 直营本人不需要再绑定归口
        if (StringUtils.hasText(req.zhirenEmpNo())) {
            ext.setZhirenEmpNo(req.zhirenEmpNo().trim());
        }
        ext.setEmploymentStatus("ACTIVE");
        ext.setUpdatedAt(LocalDateTime.now());
        if (existing == null) trackExtMapper.insert(ext);
        else trackExtMapper.updateById(ext);

        // 防飞单铁闸二：写入/刷新内部员工实名互斥守卫表（phone_hash SHA-256 + sys_user_id）
        upsertInternalMutexGuard(promoter, ext, true, null);

        auditService.log("direct.staff.create", "promoter", promoter.getId(),
                "后台指定为" + trackLabel(track) + " " + grade, null, grade);
        return listDirectStaff(track, grade, null).stream()
                .filter(vo -> vo.promoterId().equals(promoter.getId()))
                .findFirst()
                .orElseThrow(() -> new BizException("创建直营人员成功但加载视图失败"));
    }

    /** 后台管理员手动调整直营人员的等级（M1–M5 / D1–D5）。 */
    @Transactional
    public void updateDirectGrade(Long promoterId, String newGrade, String zhirenEmpNo, String reason) {
        if (!StringUtils.hasText(reason)) throw new BizException("调整直营等级必须填写原因");
        String grade = normalizeDirectGrade(newGrade);
        String track = trackForGrade(grade);
        MktPromoter p = promoterMapper.selectById(promoterId);
        if (p == null) throw new BizException("人员档案不存在: " + promoterId);
        V3Entities.PromoterTrackExt ext = trackExtMapper.selectById(promoterId);
        if (ext == null || (!TRACK_MANAGER.equals(ext.getStaffTrack()) && !TRACK_SALES.equals(ext.getStaffTrack()))) {
            throw new BizException("该人员不是直营管理人员，请先将其设为直营管理");
        }
        if (!canOwnP4(grade) && hasBoundP4(promoterId)) {
            throw new BizException(400, "V3.1 归口红线：该直营人员名下仍有成建制 P4 伙伴，请先将 P4 改绑给直营经理（M1–M5）或资深直营业务（D3–D5）后再调整为 " + grade);
        }
        String before = ext.getDirectGrade();
        ext.setStaffTrack(track);
        ext.setDirectGrade(grade);
        if (zhirenEmpNo != null) {
            ext.setZhirenEmpNo(zhirenEmpNo.trim().isEmpty() ? null : zhirenEmpNo.trim());
        }
        ext.setUpdatedAt(LocalDateTime.now());
        trackExtMapper.updateById(ext);

        promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                .eq(MktPromoter::getId, promoterId)
                .set(MktPromoter::getPositionCode, grade)
                .set(MktPromoter::getPositionSince, LocalDateTime.now())
                .set(MktPromoter::getIsInternal, 1));
        auditService.log("direct.grade.change", "promoter", promoterId, reason.trim(), before, grade);
    }

    /** 启用/停用/封禁直营人员；离职或封禁时移交 P1–P4 归口与合同归口、收回在途未签商机并写入 180 天离职互斥冷却期。 */
    @Transactional
    public int updateEmploymentStatus(Long promoterId, String employmentStatus, Long replacementOwnerId, String reason) {
        if (!StringUtils.hasText(reason)) throw new BizException("变更直营在职状态必须填写原因");
        String st = employmentStatus == null ? "" : employmentStatus.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ACTIVE", "RESIGNED", "BANNED").contains(st)) {
            throw new BizException("在职状态仅支持 ACTIVE / RESIGNED / BANNED");
        }
        V3Entities.PromoterTrackExt ext = trackExtMapper.selectById(promoterId);
        if (ext == null || (!TRACK_MANAGER.equals(ext.getStaffTrack()) && !TRACK_SALES.equals(ext.getStaffTrack()))) {
            throw new BizException("该人员不是直营管理人员");
        }
        MktPromoter departed = promoterMapper.selectById(promoterId);
        int transferred = 0;
        LocalDateTime now = LocalDateTime.now();
        if ("RESIGNED".equals(st) || "BANNED".equals(st)) {
            List<V3Entities.PromoterTrackExt> bound = trackExtMapper.selectList(
                    new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                            .eq(V3Entities.PromoterTrackExt::getInternalOwnerId, promoterId));
            Long effectiveOwnerId = null;
            if (!bound.isEmpty()) {
                if (replacementOwnerId == null || replacementOwnerId.equals(promoterId)) {
                    throw new BizException("该直营人员名下仍有 " + bound.size() + " 名 P1–P4 伙伴，停用前必须指定新的接任直营管理人员");
                }
                V3Entities.PromoterTrackExt replacementExt = requireActiveDirectStaff(replacementOwnerId);
                if (!canOwnP4(replacementExt.getDirectGrade()) && hasBoundP4(promoterId)) {
                    throw new BizException(400, "V3.1 归口红线：名下含成建制 P4 伙伴，接任直营管理人员必须为 M1–M5 或 D3–D5（当前所选为 " + replacementExt.getDirectGrade() + "）");
                }
                effectiveOwnerId = replacementOwnerId;
                transferred = trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                        .eq(V3Entities.PromoterTrackExt::getInternalOwnerId, promoterId)
                        .set(V3Entities.PromoterTrackExt::getInternalOwnerId, replacementOwnerId)
                        .set(V3Entities.PromoterTrackExt::getUpdatedAt, now));
            } else if (replacementOwnerId != null && !replacementOwnerId.equals(promoterId)) {
                requireActiveDirectStaff(replacementOwnerId);
                effectiveOwnerId = replacementOwnerId;
            } else if (departed != null && departed.getParentId() != null && !departed.getParentId().equals(promoterId)) {
                effectiveOwnerId = departed.getParentId();
            }

            // 同步移交合同归口（crm_contract_v3_ext.internal_owner_id）
            if (effectiveOwnerId != null && contractV3ExtMapper != null) {
                contractV3ExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractV3Ext>()
                        .eq(V3Entities.ContractV3Ext::getInternalOwnerId, promoterId)
                        .set(V3Entities.ContractV3Ext::getInternalOwnerId, effectiveOwnerId)
                        .set(V3Entities.ContractV3Ext::getUpdatedAt, now));
            }

            // 收回名下在途未签约客户与有效锁客记录至接任人（或直属经理）；无接任人时释放回公海
            if (effectiveOwnerId != null) {
                if (customerMapper != null) {
                    customerMapper.update(null, new LambdaUpdateWrapper<Customer>()
                            .eq(Customer::getReferrerId, promoterId)
                            .eq(Customer::getStatus, 1)
                            .set(Customer::getReferrerId, effectiveOwnerId));
                }
                if (customerLockMapper != null) {
                    customerLockMapper.update(null, new LambdaUpdateWrapper<MktCustomerLock>()
                            .eq(MktCustomerLock::getPromoterId, promoterId)
                            .in(MktCustomerLock::getStatus, 1, 2)
                            .set(MktCustomerLock::getPromoterId, effectiveOwnerId));
                }
            } else if (customerLockMapper != null) {
                customerLockMapper.update(null, new LambdaUpdateWrapper<MktCustomerLock>()
                        .eq(MktCustomerLock::getPromoterId, promoterId)
                        .in(MktCustomerLock::getStatus, 1, 2)
                        .set(MktCustomerLock::getStatus, 4)
                        .set(MktCustomerLock::getReleasedReason, "直营人员离职/封禁自动收回公海")
                        .set(MktCustomerLock::getReleasedAt, now));
            }

            // 更新防飞单互斥冷却期：离职/封禁后 180 天内严禁注册外部合作序列
            applyResignedCooldownOnMutexGuard(departed, ext, "BANNED".equals(st), now.plusDays(180));

            if ("BANNED".equals(st) && departed != null) {
                promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                        .eq(MktPromoter::getId, promoterId)
                        .set(MktPromoter::getStatus, MktPromoterService.ST_EXITED));
            }
        } else {
            upsertInternalMutexGuard(departed, ext, true, null);
        }
        ext.setEmploymentStatus(st);
        ext.setUpdatedAt(now);
        trackExtMapper.updateById(ext);
        auditService.log("direct.status.change", "promoter", promoterId,
                reason.trim() + (transferred > 0 ? "（同步移交 " + transferred + " 名伙伴给 #" + replacementOwnerId + "）" : ""),
                null, st);
        return transferred;
    }

    private void upsertInternalMutexGuard(MktPromoter promoter, V3Entities.PromoterTrackExt ext,
                                          boolean activeGuard, LocalDateTime cooldownUntil) {
        if (mutexGuardMapper == null || promoter == null) return;
        String rawPhone = promoter.jsonPhone();
        if (!StringUtils.hasText(rawPhone)) return;
        String normalizedPhone = rawPhone.trim();
        String phoneHash = sha256Hex(normalizedPhone);
        Long tenantId = promoter.getTenantId() == null ? 1L : promoter.getTenantId();
        Long sysUserId = ext.getSysUserId();
        if (sysUserId == null && sysUserMapper != null) {
            SysUser su = sysUserMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                    .eq(SysUser::getPhone, normalizedPhone)
                    .last("limit 1"));
            if (su != null) {
                sysUserId = su.getId();
                ext.setSysUserId(sysUserId);
                trackExtMapper.updateById(ext);
            }
        }
        long guardSysUserId = sysUserId != null ? sysUserId : promoter.getId();
        V3Entities.InternalDeviceMutexGuard existing = mutexGuardMapper.selectOne(
                new LambdaQueryWrapper<V3Entities.InternalDeviceMutexGuard>()
                        .eq(V3Entities.InternalDeviceMutexGuard::getTenantId, tenantId)
                        .in(V3Entities.InternalDeviceMutexGuard::getPhoneHash, phoneHash, normalizedPhone)
                        .last("limit 1"));
        LocalDateTime now = LocalDateTime.now();
        if (existing == null) {
            V3Entities.InternalDeviceMutexGuard guard = new V3Entities.InternalDeviceMutexGuard();
            guard.setTenantId(tenantId);
            guard.setSysUserId(guardSysUserId);
            guard.setPhoneHash(phoneHash);
            guard.setActiveGuard(activeGuard ? 1 : 0);
            guard.setResignedCooldownUntil(cooldownUntil);
            guard.setUpdatedAt(now);
            mutexGuardMapper.insert(guard);
        } else {
            existing.setSysUserId(guardSysUserId);
            existing.setPhoneHash(phoneHash);
            existing.setActiveGuard(activeGuard ? 1 : 0);
            existing.setResignedCooldownUntil(cooldownUntil);
            existing.setUpdatedAt(now);
            mutexGuardMapper.updateById(existing);
        }
    }

    private void applyResignedCooldownOnMutexGuard(MktPromoter promoter, V3Entities.PromoterTrackExt ext,
                                                   boolean keepActiveForBan, LocalDateTime cooldownUntil) {
        if (mutexGuardMapper == null) return;
        Long tenantId = ext.getTenantId() == null ? 1L : ext.getTenantId();
        String rawPhone = promoter == null ? null : promoter.jsonPhone();
        String normalizedPhone = StringUtils.hasText(rawPhone) ? rawPhone.trim() : null;
        String phoneHash = normalizedPhone == null ? null : sha256Hex(normalizedPhone);
        int activeFlag = keepActiveForBan ? 1 : 0;
        LocalDateTime now = LocalDateTime.now();
        int updated = 0;
        if (ext.getSysUserId() != null || phoneHash != null) {
            LambdaUpdateWrapper<V3Entities.InternalDeviceMutexGuard> uw =
                    new LambdaUpdateWrapper<V3Entities.InternalDeviceMutexGuard>()
                            .eq(V3Entities.InternalDeviceMutexGuard::getTenantId, tenantId)
                            .and(q -> {
                                boolean first = true;
                                if (ext.getSysUserId() != null) {
                                    q.eq(V3Entities.InternalDeviceMutexGuard::getSysUserId, ext.getSysUserId());
                                    first = false;
                                }
                                if (phoneHash != null) {
                                    if (!first) q.or();
                                    q.in(V3Entities.InternalDeviceMutexGuard::getPhoneHash, phoneHash, normalizedPhone);
                                }
                            })
                            .set(V3Entities.InternalDeviceMutexGuard::getActiveGuard, activeFlag)
                            .set(V3Entities.InternalDeviceMutexGuard::getResignedCooldownUntil, cooldownUntil)
                            .set(V3Entities.InternalDeviceMutexGuard::getUpdatedAt, now);
            updated = mutexGuardMapper.update(null, uw);
        }
        if (updated == 0 && promoter != null && normalizedPhone != null) {
            upsertInternalMutexGuard(promoter, ext, keepActiveForBan, cooldownUntil);
        }
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 校验某直营人员存在且为在职的直营经理(M1–M5)或直营业务(D1–D5)。 */
    public V3Entities.PromoterTrackExt requireActiveDirectStaff(Long directOwnerId) {
        if (directOwnerId == null || directOwnerId <= 0) {
            throw new BizException("必须指定一名直营管理人员（直营经理 M1–M5 或直营业务 D1–D5）");
        }
        MktPromoter owner = promoterMapper.selectById(directOwnerId);
        if (owner == null || !Integer.valueOf(MktPromoterService.ST_NORMAL).equals(owner.getStatus())) {
            throw new BizException("所选直营管理人员不存在或状态异常");
        }
        V3Entities.PromoterTrackExt ext = trackExtMapper.selectById(directOwnerId);
        if (ext == null
                || (!TRACK_MANAGER.equals(ext.getStaffTrack()) && !TRACK_SALES.equals(ext.getStaffTrack()))
                || !"ACTIVE".equalsIgnoreCase(ext.getEmploymentStatus())) {
            throw new BizException("所选人员不是在职的直营经理（M1–M5）或直营业务（D1–D5），无法作为 P1–P4 归口直营管理");
        }
        return ext;
    }

    /** 为单个 P1–P4 伙伴绑定/更换归口直营管理人员。 */
    @Transactional
    public void bindDirectOwner(Long promoterId, Long directOwnerId, String reason) {
        if (promoterId == null) throw new BizException("伙伴 ID 不能为空");
        MktPromoter partner = promoterMapper.selectById(promoterId);
        if (partner == null) throw new BizException("伙伴不存在: " + promoterId);
        if (!isExternalPCode(partner.getPositionCode())) {
            throw new BizException("仅 P1–P4 伙伴需要绑定直营管理（当前岗位为 " + partner.getPositionCode() + "）");
        }
        if (promoterId.equals(directOwnerId)) {
            throw new BizException("不能将伙伴绑定为自己的直营管理");
        }
        V3Entities.PromoterTrackExt ownerExt = requireActiveDirectStaff(directOwnerId);
        if ("P4".equalsIgnoreCase(partner.getPositionCode()) && !canOwnP4(ownerExt.getDirectGrade())) {
            throw new BizException(400, "V3.1 归口红线：成建制 P4 事业部只能绑定直营经理（M1–M5）或资深直营业务（D3–D5），不可绑定给 " + ownerExt.getDirectGrade());
        }
        V3Entities.PromoterTrackExt existing = trackExtMapper.selectById(promoterId);
        Long oldOwner = existing == null ? null : existing.getInternalOwnerId();
        V3Entities.PromoterTrackExt ext = existing == null ? new V3Entities.PromoterTrackExt() : existing;
        ext.setPromoterId(promoterId);
        ext.setTenantId(partner.getTenantId() == null ? 1L : partner.getTenantId());
        ext.setStaffTrack(TRACK_EXTERNAL);
        ext.setDirectGrade(null);
        ext.setInternalOwnerId(directOwnerId);
        if (!StringUtils.hasText(ext.getEmploymentStatus())) {
            ext.setEmploymentStatus("ACTIVE");
        }
        ext.setUpdatedAt(LocalDateTime.now());
        if (existing == null) trackExtMapper.insert(ext);
        else trackExtMapper.updateById(ext);

        String note = StringUtils.hasText(reason) ? reason.trim() : "后台绑定直营管理 " + ownerExt.getDirectGrade();
        auditService.log("promoter.direct_owner.bind", "promoter", promoterId, note, oldOwner, directOwnerId);
    }

    /** 批量为多个 P1–P4 伙伴绑定归口直营管理人员。 */
    @Transactional
    public int batchBindDirectOwner(List<Long> promoterIds, Long directOwnerId, String reason) {
        if (promoterIds == null || promoterIds.isEmpty()) {
            throw new BizException("请至少选择一名 P1–P4 伙伴");
        }
        requireActiveDirectStaff(directOwnerId);
        int count = 0;
        for (Long pid : new LinkedHashSet<>(promoterIds)) {
            bindDirectOwner(pid, directOwnerId, reason);
            count++;
        }
        return count;
    }

    /** 校验某直营人员名下是否绑定有成建制 P4 伙伴。 */
    private boolean hasBoundP4(Long directOwnerId) {
        List<V3Entities.PromoterTrackExt> bound = trackExtMapper.selectList(
                new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .eq(V3Entities.PromoterTrackExt::getInternalOwnerId, directOwnerId));
        if (bound.isEmpty()) return false;
        List<Long> ids = bound.stream().map(V3Entities.PromoterTrackExt::getPromoterId).toList();
        return promoterMapper.selectBatchIds(ids).stream()
                .anyMatch(p -> "P4".equalsIgnoreCase(p.getPositionCode()));
    }

    /** 查询某直营人员名下绑定的所有 P1–P4 伙伴。 */
    public List<BoundPartnerVO> listBoundPartners(Long directOwnerId) {
        MktPromoter owner = promoterMapper.selectById(directOwnerId);
        V3Entities.PromoterTrackExt ownerExt = trackExtMapper.selectById(directOwnerId);
        List<V3Entities.PromoterTrackExt> rows = trackExtMapper.selectList(
                new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .eq(V3Entities.PromoterTrackExt::getInternalOwnerId, directOwnerId));
        if (rows.isEmpty()) return List.of();
        List<Long> ids = rows.stream().map(V3Entities.PromoterTrackExt::getPromoterId).toList();
        return promoterMapper.selectBatchIds(ids).stream()
                .filter(p -> isExternalPCode(p.getPositionCode()))
                .sorted(Comparator.comparing(MktPromoter::getId).reversed())
                .map(p -> new BoundPartnerVO(
                        p.getId(), p.getName(), p.jsonPhone(), p.getInviteCode(), p.getPositionCode(),
                        p.getStatus(), directOwnerId,
                        owner == null ? null : owner.getName(),
                        ownerExt == null ? null : ownerExt.getDirectGrade(),
                        p.getCreateTime()))
                .toList();
    }

    /** 查询尚未绑定有效直营管理人员的 P1–P4 伙伴列表（用于后台补绑提醒与批量绑定）。 */
    public List<BoundPartnerVO> listUnboundPartners() {
        List<MktPromoter> externals = promoterMapper.selectList(
                new LambdaQueryWrapper<MktPromoter>()
                        .in(MktPromoter::getPositionCode, List.of("P1", "P2", "P3", "P4"))
                        .ne(MktPromoter::getStatus, MktPromoterService.ST_EXITED)
                        .orderByDesc(MktPromoter::getId));
        if (externals.isEmpty()) return List.of();
        Set<Long> activeDirectIds = activeDirectStaffIds();
        List<Long> extIds = externals.stream().map(MktPromoter::getId).toList();
        Map<Long, V3Entities.PromoterTrackExt> extMap = trackExtMapper.selectBatchIds(extIds).stream()
                .collect(Collectors.toMap(V3Entities.PromoterTrackExt::getPromoterId, Function.identity(), (a, b) -> a));
        List<BoundPartnerVO> unbound = new ArrayList<>();
        for (MktPromoter p : externals) {
            V3Entities.PromoterTrackExt ext = extMap.get(p.getId());
            Long ownerId = ext == null ? null : ext.getInternalOwnerId();
            if (ownerId != null && activeDirectIds.contains(ownerId)) {
                continue;
            }
            unbound.add(new BoundPartnerVO(
                    p.getId(), p.getName(), p.jsonPhone(), p.getInviteCode(), p.getPositionCode(),
                    p.getStatus(), null, null, null, p.getCreateTime()));
        }
        return unbound;
    }

    /** 批量加载伙伴的直营轨道与绑定归口信息，供列表/详情展示（零跨表 collation JOIN 风险）。 */
    public Map<Long, PromoterDirectMeta> loadDirectMetaMap(Collection<Long> promoterIds) {
        if (promoterIds == null || promoterIds.isEmpty()) return Map.of();
        List<V3Entities.PromoterTrackExt> exts = trackExtMapper.selectBatchIds(new ArrayList<>(new LinkedHashSet<>(promoterIds)));
        if (exts.isEmpty()) return Map.of();

        Set<Long> ownerIds = exts.stream()
                .map(V3Entities.PromoterTrackExt::getInternalOwnerId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, MktPromoter> ownerPromoters = ownerIds.isEmpty() ? Map.of()
                : promoterMapper.selectBatchIds(ownerIds).stream()
                .collect(Collectors.toMap(MktPromoter::getId, Function.identity(), (a, b) -> a));
        Map<Long, V3Entities.PromoterTrackExt> ownerExts = ownerIds.isEmpty() ? Map.of()
                : trackExtMapper.selectBatchIds(ownerIds).stream()
                .collect(Collectors.toMap(V3Entities.PromoterTrackExt::getPromoterId, Function.identity(), (a, b) -> a));

        Map<Long, PromoterDirectMeta> result = new HashMap<>();
        for (V3Entities.PromoterTrackExt ext : exts) {
            Long ownerId = ext.getInternalOwnerId();
            MktPromoter owner = ownerId == null ? null : ownerPromoters.get(ownerId);
            V3Entities.PromoterTrackExt ownerExt = ownerId == null ? null : ownerExts.get(ownerId);
            result.put(ext.getPromoterId(), new PromoterDirectMeta(
                    ext.getStaffTrack(),
                    ext.getDirectGrade(),
                    owner == null ? null : ownerId,
                    owner == null ? null : owner.getName(),
                    ownerExt == null ? null : ownerExt.getDirectGrade(),
                    ownerExt == null ? null : ownerExt.getStaffTrack()
            ));
        }
        return result;
    }

    /** 获取某直营人员名下绑定的伙伴 ID 集合（供伙伴列表筛选）。 */
    public List<Long> boundPartnerIdsOf(Long internalOwnerId) {
        if (internalOwnerId == null) return List.of();
        return trackExtMapper.selectList(new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .eq(V3Entities.PromoterTrackExt::getInternalOwnerId, internalOwnerId))
                .stream().map(V3Entities.PromoterTrackExt::getPromoterId).toList();
    }

    /** 获取所有已绑定有效直营管理人员的伙伴 ID 集合（供未绑定筛选）。 */
    public Set<Long> allBoundExternalPartnerIds() {
        Set<Long> activeDirect = activeDirectStaffIds();
        if (activeDirect.isEmpty()) return Set.of();
        return trackExtMapper.selectList(new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .in(V3Entities.PromoterTrackExt::getInternalOwnerId, activeDirect))
                .stream().map(V3Entities.PromoterTrackExt::getPromoterId).collect(Collectors.toSet());
    }

    private Set<Long> activeDirectStaffIds() {
        List<V3Entities.PromoterTrackExt> directExts = trackExtMapper.selectList(
                new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .in(V3Entities.PromoterTrackExt::getStaffTrack, List.of(TRACK_MANAGER, TRACK_SALES))
                        .eq(V3Entities.PromoterTrackExt::getEmploymentStatus, "ACTIVE"));
        if (directExts.isEmpty()) return Set.of();
        List<Long> ids = directExts.stream().map(V3Entities.PromoterTrackExt::getPromoterId).toList();
        return promoterMapper.selectBatchIds(ids).stream()
                .filter(p -> Integer.valueOf(MktPromoterService.ST_NORMAL).equals(p.getStatus()))
                .map(MktPromoter::getId)
                .collect(Collectors.toSet());
    }

    private Map<Long, Integer> countBoundPartnersByOwner(List<Long> ownerIds) {
        if (ownerIds == null || ownerIds.isEmpty()) return Map.of();
        List<V3Entities.PromoterTrackExt> children = trackExtMapper.selectList(
                new LambdaQueryWrapper<V3Entities.PromoterTrackExt>()
                        .in(V3Entities.PromoterTrackExt::getInternalOwnerId, ownerIds));
        if (children.isEmpty()) return Map.of();
        List<Long> childIds = children.stream().map(V3Entities.PromoterTrackExt::getPromoterId).toList();
        Set<Long> activeExternalIds = promoterMapper.selectBatchIds(childIds).stream()
                .filter(p -> isExternalPCode(p.getPositionCode())
                        && !Integer.valueOf(MktPromoterService.ST_EXITED).equals(p.getStatus()))
                .map(MktPromoter::getId)
                .collect(Collectors.toSet());
        Map<Long, Integer> counts = new HashMap<>();
        for (V3Entities.PromoterTrackExt child : children) {
            if (activeExternalIds.contains(child.getPromoterId())) {
                counts.merge(child.getInternalOwnerId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    private static List<V3Entities.DirectGradeRule> defaultGradeRules() {
        List<V3Entities.DirectGradeRule> list = new ArrayList<>();
        // V3.1 全面切换零底薪：M1~M5 / D1~D5 固定底薪与 20% 考核薪全部归零，由 S1~S6 动作计件 + 最低工资托底 + 双池提成核算
        String[][] seeds = {
                {"D1", "STAFF_D", "1", "0.00", "0.00", "0.00"},
                {"D2", "STAFF_D", "2", "0.00", "0.00", "0.00"},
                {"D3", "STAFF_D", "3", "0.00", "0.00", "0.00"},
                {"D4", "STAFF_D", "4", "0.00", "0.00", "0.00"},
                {"D5", "STAFF_D", "5", "0.00", "0.00", "0.00"},
                {"M1", "MANAGER_M", "1", "0.00", "0.00", "0.00"},
                {"M2", "MANAGER_M", "2", "0.00", "0.00", "0.00"},
                {"M3", "MANAGER_M", "3", "0.00", "0.00", "0.00"},
                {"M4", "MANAGER_M", "4", "0.00", "0.00", "0.00"},
                {"M5", "MANAGER_M", "5", "0.00", "0.00", "0.00"}
        };
        for (String[] s : seeds) {
            V3Entities.DirectGradeRule r = new V3Entities.DirectGradeRule();
            r.setGradeCode(s[0]);
            r.setRoleType(s[1]);
            r.setTierLevel(Integer.parseInt(s[2]));
            r.setBasePay(new BigDecimal(s[3]));
            r.setKpiBasePay(new BigDecimal(s[4]));
            r.setTotalFixedPay(new BigDecimal(s[5]));
            list.add(r);
        }
        return list;
    }
}
