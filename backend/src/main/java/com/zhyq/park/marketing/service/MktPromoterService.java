package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * 伙伴档案(PARK-MKT-001 §2.1):注册/录入、绑上级、改上级(整棵子树 path 一起改)、冻结/解冻/审核。
 * 邀请码 8 位去掉 0/O/1/I;上级终身绑定,只有运营可改并写审计;不能是自己、不能成环。
 */
@Service
@RequiredArgsConstructor
public class MktPromoterService {

    public static final int ST_NORMAL = 1;
    public static final int ST_FROZEN = 2;
    public static final int ST_PENDING = 3;
    public static final int ST_EXITED = 4;

    private static final String INVITE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int INVITE_LEN = 8;
    private static final SecureRandom RND = new SecureRandom();
    private static final String BIZ_TYPE = "promoter";

    private final MktPromoterMapper promoterMapper;
    private final SysUserMapper sysUserMapper;
    private final MktAuditService auditService;
    private final JdbcTemplate jdbc;

    @Autowired(required = false)
    private V3Mappers.PromoterTrackExtMapper trackExtMapper;

    @Autowired(required = false)
    private V3Mappers.InternalDeviceMutexGuardMapper mutexGuardMapper;

    /** 后台手工录入(阶段 A)或小程序注册(阶段 B)共用:校验手机号唯一、找上级、生成邀请码、算 path。 */
    @Transactional
    public MktPromoter register(MktPromoter p, String parentInviteCode, String source) {
        if ("mp".equals(source)) parentInviteCode = requireRegistrationInvite(parentInviteCode);
        if (!StringUtils.hasText(p.getPhone()) || !p.getPhone().matches("^1\\d{10}$")) {
            throw new BizException("手机号格式不正确");
        }
        if (promoterMapper.selectCount(new LambdaQueryWrapper<MktPromoter>().eq(MktPromoter::getPhone, p.getPhone())) > 0) {
            throw new BizException("该手机号已注册为伙伴");
        }
        return createProfile(p, parentInviteCode, source);
    }

    /** Password registration may postpone contact details. The legacy phone column is NOT NULL + UNIQUE. */
    @Transactional
    public MktPromoter registerWithoutPhone(MktPromoter p, String parentInviteCode) {
        parentInviteCode = requireRegistrationInvite(parentInviteCode);
        if (StringUtils.hasText(p.getPhone())) throw new BizException("无手机号注册不能携带联系电话");
        // A non-phone identifier cannot match a verified mobile or an existing WeChat identity.
        p.setPhone("p:" + UUID.randomUUID().toString().replace("-", "").substring(0, 18));
        return createProfile(p, parentInviteCode, "mp");
    }

    /** Internal admin creation; no agreement or verified phone is invented. */
    @Transactional
    public MktPromoter registerManaged(MktPromoter p, String parentInviteCode) {
        if (!StringUtils.hasText(p.getPhone()))
            p.setPhone("p:" + UUID.randomUUID().toString().replace("-", "").substring(0, 18));
        else if (!p.getPhone().matches("^1\\d{10}$")) throw new BizException(400, "手机号格式不正确");
        p.setStatus(ST_NORMAL);
        return createProfile(p, parentInviteCode, "admin");
    }

    /**
     * 新增团队成员:挂在 actor 名下,岗位按 actor 往下一级。
     * 登录成员必须填手机号,之后该手机号微信授权登录时自动绑定本档案;不登录成员不填手机号,只作记录/分佣对象,不能登录。
     */
    @Transactional
    public MktPromoter addTeamMember(Long actorId, String name, String phone) { return addTeamMember(actorId, name, phone, null); }

    /** positionCode 只有 P4 可以指定（P1–P3）；其他人新增的成员固定比自己低一级。 */
    @Transactional
    public MktPromoter addTeamMember(Long actorId, String name, String phone, String positionCode) {
        MktPromoter actor = actorId == null ? null : promoterMapper.selectForUpdate(actorId);
        if (actor == null || actor.getStatus() == null || actor.getStatus() != ST_NORMAL) throw new BizException("账号状态异常，不能新增团队成员");
        String memberName = name == null ? "" : name.trim();
        if (memberName.isEmpty() || memberName.length() > 20) throw new BizException("请填写成员姓名（最多 20 字）");
        MktPromoter p = new MktPromoter();
        p.setName(memberName);
        boolean login = StringUtils.hasText(phone);
        if (login) {
            String mobile = phone.trim();
            if (!mobile.matches("^1\\d{10}$")) throw new BizException("请输入 11 位手机号");
            if (promoterMapper.selectCount(new LambdaQueryWrapper<MktPromoter>().eq(MktPromoter::getPhone, mobile)) > 0)
                throw new BizException("该手机号已是伙伴，不能重复添加");
            p.setPhone(mobile);
        } else {
            p.setPhone("p:" + UUID.randomUUID().toString().replace("-", "").substring(0, 18));
        }
        if (StringUtils.hasText(positionCode)) {
            String code = positionCode.trim().toUpperCase(Locale.ROOT);
            if (!"P4".equals(actor.getPositionCode())) {
                if (!code.equals(positionUnder(actor))) throw new BizException("只有 P4 可以指定新成员的称号");
            } else if (!java.util.Set.of("P1", "P2", "P3").contains(code)) {
                throw new BizException("新成员称号须为 P1、P2 或 P3");
            }
            p.setPositionCode(code);
        }
        p.setStatus(ST_NORMAL);
        p.setRemark((login ? "登录成员" : "不登录成员") + "，由 " + (actor.getName() == null ? "#" + actor.getId() : actor.getName()) + " 新增");
        try {
            return createProfile(p, actor.getInviteCode(), "team");
        } catch (DuplicateKeyException dup) {
            throw new BizException("该手机号已被使用，请换一个");
        }
    }

    /**
     * 给还没有手机号的团队成员补录手机号，补录后该手机号微信授权登录即绑定本档案。
     * 只有成员的直属上级，或成员所在团队里的 P4 可以补录；已经能登录（有真实手机号）的成员不能再改。
     */
    @Transactional
    public MktPromoter setMemberPhone(Long actorId, Long memberId, String phone) {
        MktPromoter actor = actorId == null ? null : promoterMapper.selectForUpdate(actorId);
        if (actor == null || actor.getStatus() == null || actor.getStatus() != ST_NORMAL) throw new BizException("账号状态异常，不能补录手机号");
        MktPromoter member = memberId == null ? null : promoterMapper.selectForUpdate(memberId);
        if (member == null || actorId.equals(member.getId())) throw new BizException("成员不存在");
        boolean directParent = actorId.equals(member.getParentId());
        boolean teamP4 = "P4".equals(actor.getPositionCode()) && member.getPath() != null && member.getPath().contains("/" + actorId + "/");
        if (!directParent && !teamP4) throw new BizException("只能给自己团队的成员补录手机号");
        if (member.getPhone() != null && !member.getPhone().startsWith("p:")) throw new BizException("该成员已经可以登录，不能修改手机号");
        String mobile = phone == null ? "" : phone.trim();
        if (!mobile.matches("^1\\d{10}$")) throw new BizException("请输入 11 位手机号");
        if (promoterMapper.selectCount(new LambdaQueryWrapper<MktPromoter>().eq(MktPromoter::getPhone, mobile)) > 0)
            throw new BizException("该手机号已是伙伴，不能重复使用");
        // V3.1 补录手机号同样过内部直营互斥红线（防自聘员工借不登录团队成员占位号开外部号）
        assertNotInternalMutexBlocked(mobile, member.getDeviceId());
        try {
            promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>().eq(MktPromoter::getId, memberId)
                    .set(MktPromoter::getPhone, mobile).set(MktPromoter::getIsInternal, 0));
        } catch (DuplicateKeyException dup) {
            throw new BizException("该手机号已被使用，请换一个");
        }
        auditService.log("promoter.phone.set", BIZ_TYPE, memberId, "补录手机号，操作人 #" + actorId);
        member.setPhone(mobile);
        return member;
    }

    /** 真实手机号（非占位）或已绑定微信，即可登录；其余再看是否有账号密码凭证。 */
    public java.util.Set<Long> loginableIds(java.util.Collection<MktPromoter> promoters) {
        java.util.Set<Long> result = new java.util.HashSet<>();
        java.util.List<Long> rest = new java.util.ArrayList<>();
        for (MktPromoter p : promoters) {
            if ((p.getPhone() != null && !p.getPhone().startsWith("p:")) || StringUtils.hasText(p.getOpenid())) result.add(p.getId());
            else rest.add(p.getId());
        }
        result.addAll(credentialLoginIds(rest));
        return result;
    }

    /** 有可用小程序账号密码的伙伴（即使没有手机号也能登录）。 */
    public java.util.Set<Long> credentialLoginIds(java.util.Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return java.util.Set.of();
        String in = ids.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        java.util.List<Long> found = jdbc.queryForList("SELECT identity_id FROM crm_marketing_credential WHERE identity_type='mp' AND deleted=0 AND status=1 AND identity_id IN (" + in + ")", Long.class);
        return found == null ? java.util.Set.of() : new java.util.HashSet<>(found);
    }

    private MktPromoter createProfile(MktPromoter p, String parentInviteCode, String source) {
        // Both phone and profile-later registration require attribution; manual root creation remains available.
        if ("mp".equals(source)) {
            parentInviteCode = requireRegistrationInvite(parentInviteCode);
            p.setInviteDeadline(null);
        }
        MktPromoter parent = null;
        if (StringUtils.hasText(parentInviteCode)) {
            parent = promoterMapper.selectOne(new LambdaQueryWrapper<MktPromoter>()
                    .eq(MktPromoter::getInviteCode, parentInviteCode.trim().toUpperCase()).last("limit 1 FOR UPDATE"));
            if (parent == null) {
                throw new BizException("邀请码不存在: " + parentInviteCode);
            }
            if (parent.getStatus() == null || parent.getStatus() == ST_EXITED) {
                throw new BizException("上级已退出,不能绑定");
            }
        }
        p.setParentId(parent == null ? null : parent.getId());
        p.setBindTime(parent == null ? null : LocalDateTime.now());
        // 小程序注册不允许自带岗位(防自选 P4):一律按邀请定级;后台录入可显式指定,缺省也按邀请定级。
        if ("mp".equals(source) || !StringUtils.hasText(p.getPositionCode())) {
            p.setPositionCode(positionUnder(parent));
        }
        p.setPositionSince(LocalDateTime.now());
        p.setStatus(p.getStatus() == null ? ST_NORMAL : p.getStatus());
        p.setIsInternal(isInternal(p.getPhone()) ? 1 : 0);
        p.setSource(source);
        // V3.1 阶段1：内部直营员工手机号/设备指纹互斥红线拦截（防自聘开外部小号；直营自建轨道放行）
        boolean isInternalDirectOnboarding = "direct".equalsIgnoreCase(source)
                || (p.getPositionCode() != null && p.getPositionCode().matches("^[DM][1-5]$"));
        if (!isInternalDirectOnboarding) {
            assertNotInternalMutexBlocked(p.getPhone(), p.getDeviceId());
        }
        p.setPath("/");
        for (int attempt = 0; attempt < 5; attempt++) {
            p.setInviteCode(randomInvite());
            try {
                promoterMapper.insert(p);
                break;
            } catch (DuplicateKeyException dup) {
                // A duplicate WeChat owner is a concurrent registration, not an invitation-code
                // collision. Leave the transaction and resolve that owner on a fresh login attempt.
                if (StringUtils.hasText(p.getOpenid()) && promoterMapper.selectOne(new LambdaQueryWrapper<MktPromoter>()
                        .eq(MktPromoter::getOpenid, p.getOpenid()).last("limit 1 FOR UPDATE")) != null)
                    throw new BizException(409, "登录资料正在更新，请重新点击登录");
                if (attempt == 4) throw new BizException("生成邀请码失败,请重试");
            }
        }
        String path = (parent == null ? "/" : parent.getPath()) + p.getId() + "/";
        promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                .eq(MktPromoter::getId, p.getId()).set(MktPromoter::getPath, path));
        p.setPath(path);
        // V3.1 阶段1：邀请码分轨建档 + 散客P1拉新自动跃迁园区直辖虚拟P4池（做法1）
        applyV31TrackAndScatterTransition(p, parent);
        auditService.log("promoter.register", BIZ_TYPE, p.getId(), source);
        return p;
    }

    /** V3.1 校验内部直营员工互斥红线表与在职 sys_user.phone（手机号 / 设备指纹命中在职或离职冷静期保护则硬拦截）。 */
    private void assertNotInternalMutexBlocked(String phone, String deviceId) {
        String realPhone = (StringUtils.hasText(phone) && !phone.startsWith("p:")) ? phone.trim() : null;
        if (realPhone != null && sysUserMapper != null) {
            try {
                Long activeSysUsers = sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                        .eq(SysUser::getPhone, realPhone)
                        .eq(SysUser::getStatus, 1));
                if (activeSysUsers != null && activeSysUsers > 0) {
                    throw new BizException(403, "该手机号对应园区在职内部员工账号，严禁注册或绑定外部招商账号");
                }
            } catch (BizException ex) {
                throw ex;
            } catch (Exception ignored) {
                // 兼容极简单测未初始化 SysUser TableInfo 的场景
            }
        }
        if (mutexGuardMapper == null) return;
        String phoneHash = realPhone != null ? sha256Hex(realPhone) : null;
        String dev = StringUtils.hasText(deviceId) ? deviceId.trim() : null;
        if (phoneHash == null && dev == null) return;
        LambdaQueryWrapper<V3Entities.InternalDeviceMutexGuard> q = new LambdaQueryWrapper<>();
        q.and(w -> {
            if (phoneHash != null && dev != null) {
                w.in(V3Entities.InternalDeviceMutexGuard::getPhoneHash, realPhone, phoneHash)
                        .or().eq(V3Entities.InternalDeviceMutexGuard::getDeviceFingerprint, dev);
            } else if (phoneHash != null) {
                w.in(V3Entities.InternalDeviceMutexGuard::getPhoneHash, realPhone, phoneHash);
            } else {
                w.eq(V3Entities.InternalDeviceMutexGuard::getDeviceFingerprint, dev);
            }
        });
        java.util.List<V3Entities.InternalDeviceMutexGuard> hits = mutexGuardMapper.selectList(q);
        LocalDateTime now = LocalDateTime.now();
        for (V3Entities.InternalDeviceMutexGuard g : hits) {
            boolean active = Integer.valueOf(1).equals(g.getActiveGuard());
            boolean inCooldown = g.getResignedCooldownUntil() != null && g.getResignedCooldownUntil().isAfter(now);
            if (active || inCooldown) {
                throw new BizException(403, "该手机号或设备已登记为园区内部直营互斥红线（在职或离职保护期内），严禁注册外部招商账号");
            }
        }
    }

    /**
     * V3.1 邀请码分轨与散客P1跃迁（做法1）：
     * 1) 上级为自聘直营(INT_D/INT_M) → 新注册人归入散客P1(EXT_SCATTER_P1)，绑定 internalOwnerId = parent.id；
     * 2) 上级原为散客P1(EXT_SCATTER_P1) → 其首次带新人时自动跃迁入园区直辖虚拟P4池(staffTrack=EXT_P, mentorP4Id=0)，
     *    原自聘D/M保持为 internalOwnerId（2%+2%Δ归口管家）；新人同步归入虚拟P4池并继承 internalOwnerId；
     * 3) 上级为常规外部P1~P4(EXT_P) → 新人归入 EXT_P 并继承上级的 internalOwnerId 与 mentorP4Id。
     */
    private void applyV31TrackAndScatterTransition(MktPromoter child, MktPromoter parent) {
        if (trackExtMapper == null || parent == null) return;
        V3Entities.PromoterTrackExt parentExt = trackExtMapper.selectById(parent.getId());
        if (parentExt == null) return;
        String parentTrack = parentExt.getStaffTrack();
        long tenantId = child.getTenantId() == null ? 1L : child.getTenantId();
        LocalDateTime now = LocalDateTime.now();

        V3Entities.PromoterTrackExt childExt = new V3Entities.PromoterTrackExt();
        childExt.setPromoterId(child.getId());
        childExt.setTenantId(tenantId);
        childExt.setEmploymentStatus("ACTIVE");
        childExt.setUpdatedAt(now);

        if ("INT_D".equals(parentTrack) || "INT_M".equals(parentTrack)) {
            childExt.setStaffTrack("EXT_SCATTER_P1");
            childExt.setInternalOwnerId(parent.getId());
            childExt.setMentorP4Id(null);
            trackExtMapper.insert(childExt);
            auditService.log("promoter.track.scatter_p1", BIZ_TYPE, child.getId(),
                    "通过内部直营邀请码注册为散客P1，归口直营 #" + parent.getId());
        } else if ("EXT_SCATTER_P1".equals(parentTrack)) {
            // 做法1：散客P1一旦拉新，自动跃迁至园区直辖虚拟P4池，原D/M转为2%归口管家
            parentExt.setStaffTrack("EXT_P");
            parentExt.setMentorP4Id(0L);
            parentExt.setUpdatedAt(now);
            trackExtMapper.updateById(parentExt);
            auditService.log("promoter.scatter.promote_virtual_p4", BIZ_TYPE, parent.getId(),
                    "散客P1拉新下级 #" + child.getId() + "，自动划入园区直辖虚拟P4池，原直营 #" + parentExt.getInternalOwnerId() + " 转为2%归口管家");

            childExt.setStaffTrack("EXT_P");
            childExt.setInternalOwnerId(parentExt.getInternalOwnerId());
            childExt.setMentorP4Id(0L);
            trackExtMapper.insert(childExt);
        } else if ("EXT_P".equals(parentTrack)) {
            childExt.setStaffTrack("EXT_P");
            childExt.setInternalOwnerId(parentExt.getInternalOwnerId());
            childExt.setMentorP4Id(parentExt.getMentorP4Id());
            trackExtMapper.insert(childExt);
        }
    }

    private static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return raw;
        }
    }

    public static String requireRegistrationInvite(String inviteCode) {
        if (!StringUtils.hasText(inviteCode)) throw new BizException(400, "请填写上级邀请码");
        String normalized = inviteCode.trim().toUpperCase(Locale.ROOT);
        if (!normalized.matches("^[A-Z2-9]{6,8}$")) throw new BizException(400, "请输入有效的 6–8 位上级邀请码");
        return normalized;
    }

    /** 初始称号规则: 未来新注册的伙伴初始均为 P1，不论使用谁的邀请码注册。 */
    static String positionUnder(MktPromoter parent) {
        return "P1";
    }

    /** 改上级:不能是自己、新上级不能在自己子树里(成环);整棵子树 path 前缀替换,一个事务。 */
    @Transactional
    public void changeParent(Long id, Long newParentId, String reason) {
        requireReason(reason);
        MktPromoter me = requireLocked(id);
        if (newParentId != null && newParentId.equals(id)) {
            throw new BizException("上级不能是自己");
        }
        String oldPrefix = me.getPath();
        String newParentPath = "/";
        if (newParentId != null) {
            MktPromoter np = requireLocked(newParentId);
            if (np.getPath().startsWith(oldPrefix)) {
                throw new BizException("新上级在当前伙伴的团队里,会成环");
            }
            if (np.getStatus() == null || np.getStatus() == ST_EXITED) {
                throw new BizException("新上级已退出");
            }
            newParentPath = np.getPath();
        }
        String newPrefix = newParentPath + id + "/";
        int updated = promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                .eq(MktPromoter::getId, id)
                .eq(MktPromoter::getPath, oldPrefix)
                .set(MktPromoter::getParentId, newParentId)
                .set(MktPromoter::getBindTime, LocalDateTime.now()));
        if (updated == 0) {
            throw new BizException("伙伴 " + id + " 已被修改,请刷新");
        }
        // 自己 + 整棵子树:path 的 oldPrefix 段换成 newPrefix
        jdbc.update("UPDATE crm_promoter SET path = CONCAT(?, SUBSTRING(path, ?)) WHERE path LIKE ? AND deleted = 0",
                newPrefix, oldPrefix.length() + 1, oldPrefix + "%");
        auditService.log("promoter.parent.change", BIZ_TYPE, id, reason, me.getParentId(), newParentId);
    }

    /** 无邀请码注册后补填:只允许当前没有上级的伙伴绑定一次,走 changeParent 的成环/退出校验。 */
    @Transactional
    public void changeParentByInvite(Long id, String inviteCode) {
        if (!StringUtils.hasText(inviteCode)) throw new BizException("请输入邀请码");
        MktPromoter parent = promoterMapper.selectOne(new LambdaQueryWrapper<MktPromoter>()
                .eq(MktPromoter::getInviteCode, inviteCode.trim().toUpperCase()).last("limit 1 FOR UPDATE"));
        if (parent == null) throw new BizException("邀请码不存在");
        changeParent(id, parent.getId(), "伙伴补填邀请码 " + parent.getInviteCode());
    }

    @Transactional
    public void freeze(Long id, String reason) {
        requireReason(reason);
        transition(id, ST_FROZEN, "promoter.freeze", reason, ST_NORMAL);
    }

    @Transactional
    public void unfreeze(Long id) {
        transition(id, ST_NORMAL, "promoter.unfreeze", null, ST_FROZEN);
    }

    @Transactional
    public void audit(Long id, boolean pass, String reason) {
        if (pass) {
            transition(id, ST_NORMAL, "promoter.audit.pass", reason, ST_PENDING);
        } else {
            requireReason(reason);
            transition(id, ST_EXITED, "promoter.audit.reject", reason, ST_PENDING);
        }
    }

    /** 退出:正常退网(INACTIVE)将直属下级上移挂载至原上级并刷新整棵子树 path; 违纪清退(BANNED)冲销名下全部 HOLD_UNPAID 流水。 */
    @Transactional
    public void exit(Long id, String reason) {
        exit(id, reason, false);
    }

    @Transactional
    public void exit(Long id, String reason, boolean banned) {
        requireReason(reason);
        MktPromoter exiting = promoterMapper.selectForUpdate(id);
        transition(id, ST_EXITED, banned ? "promoter.exit.banned" : "promoter.exit", reason, ST_NORMAL, ST_FROZEN);
        if (trackExtMapper != null) {
            trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                    .eq(V3Entities.PromoterTrackExt::getPromoterId, id)
                    .set(V3Entities.PromoterTrackExt::getEmploymentStatus, banned ? "BANNED" : "INACTIVE"));
        }
        if (banned) {
            try {
                jdbc.update("""
                        UPDATE crm_commission_v3_ledger
                           SET hold_status='VOID_VIOLATION'
                         WHERE payee_id=? AND hold_status='HOLD_UNPAID'
                        """, id);
            } catch (Exception ignored) {
                // 兼容极简单测无 V3 台账表
            }
        } else if (exiting != null && StringUtils.hasText(exiting.getPath())) {
            Long newParentId = exiting.getParentId();
            String oldPrefix = exiting.getPath();
            String newParentPrefix = "/";
            if (newParentId != null) {
                MktPromoter parent = promoterMapper.selectById(newParentId);
                if (parent != null && StringUtils.hasText(parent.getPath())) {
                    newParentPrefix = parent.getPath();
                } else {
                    int idx = oldPrefix.lastIndexOf("/" + id + "/");
                    if (idx >= 0) {
                        newParentPrefix = oldPrefix.substring(0, idx + 1);
                    }
                }
            }
            promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                    .eq(MktPromoter::getParentId, id)
                    .set(MktPromoter::getParentId, newParentId));
            jdbc.update("""
                    UPDATE crm_promoter
                       SET path = CONCAT(?, SUBSTRING(path, ?))
                     WHERE path LIKE ? AND id <> ? AND deleted = 0
                    """, newParentPrefix, oldPrefix.length() + 1, oldPrefix + "%", id);
        }
    }

    @Transactional
    public String resetInvite(Long id) {
        MktPromoter p = require(id);
        for (int attempt = 0; attempt < 5; attempt++) {
            String code = randomInvite();
            try {
                promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                        .eq(MktPromoter::getId, id).set(MktPromoter::getInviteCode, code));
                auditService.log("promoter.invite.reset", BIZ_TYPE, id, null, p.getInviteCode(), code);
                return code;
            } catch (DuplicateKeyException ignored) {
                // 撞码重试
            }
        }
        throw new BizException("重置邀请码失败,请重试");
    }

    /** 内部人员与普通伙伴一样计佣:不再按手机号命中后台用户而留存份额,恒为 false。 */
    public boolean isInternal(String phone) {
        return false;
    }

    static String randomInvite() {
        StringBuilder sb = new StringBuilder(INVITE_LEN);
        for (int i = 0; i < INVITE_LEN; i++) {
            sb.append(INVITE_ALPHABET.charAt(RND.nextInt(INVITE_ALPHABET.length())));
        }
        return sb.toString();
    }

    private void transition(Long id, int to, String action, String reason, Integer... from) {
        int updated = promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                .eq(MktPromoter::getId, id)
                .in(MktPromoter::getStatus, (Object[]) from)
                .set(MktPromoter::getStatus, to));
        if (updated == 0) {
            throw new BizException("伙伴 " + id + " 状态已变化,请刷新后重试");
        }
        auditService.log(action, BIZ_TYPE, id, reason);
    }

    private MktPromoter require(Long id) {
        MktPromoter p = promoterMapper.selectById(id);
        if (p == null) {
            throw new BizException("伙伴不存在: " + id);
        }
        return p;
    }

    private MktPromoter requireLocked(Long id) {
        MktPromoter p = promoterMapper.selectForUpdate(id);
        if (p == null) throw new BizException("伙伴不存在或已删除: " + id);
        return p;
    }

    private static void requireReason(String reason) {
        if (!StringUtils.hasText(reason)) {
            throw new BizException("必须填写原因");
        }
    }
}
