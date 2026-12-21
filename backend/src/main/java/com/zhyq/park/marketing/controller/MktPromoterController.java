package com.zhyq.park.marketing.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktPositionHistory;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.entity.MktPromoterCommission;
import com.zhyq.park.marketing.entity.MktReferralOrder;
import com.zhyq.park.marketing.entity.MktWithdrawal;
import com.zhyq.park.marketing.mapper.MktPositionHistoryMapper;
import com.zhyq.park.marketing.mapper.MktPromoterCommissionMapper;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.mapper.MktReferralOrderMapper;
import com.zhyq.park.marketing.mapper.MktWithdrawalMapper;
import com.zhyq.park.marketing.service.MktPositionReviewService;
import com.zhyq.park.marketing.service.MktPromoterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Tag(name = "全民营销-伙伴管理")
@RestController
@RequestMapping("/crm/marketing/promoter")
@RequiredArgsConstructor
public class MktPromoterController {

    private final com.zhyq.park.marketing.service.MktPromoterAccountService accountService;
    private final MktPromoterMapper promoterMapper;
    private final MktPromoterService promoterService;
    private final com.zhyq.park.marketing.service.MktPromoterDeletionService deletionService;
    private final MktPositionReviewService reviewService;
    private final MktPositionHistoryMapper historyMapper;
    private final MktPromoterCommissionMapper commissionMapper;
    private final MktReferralOrderMapper orderMapper;
    private final MktWithdrawalMapper withdrawalMapper;
    private final CustomerMapper customerMapper;

    /** 非构造注入：加载直营管理轨道与 P1–P4 强制归口直营管理绑定（保持既有构造器单测兼容）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.zhyq.park.marketing.service.MktDirectStaffService directStaffService;

    @Operation(summary = "分页")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/page")
    public Result<PageResult<PromoterVO>> page(@RequestParam(defaultValue = "1") int pageNo,
                                                @RequestParam(defaultValue = "10") int pageSize,
                                                @RequestParam(required = false) String keyword,
                                                @RequestParam(required = false) String positionCode,
                                                @RequestParam(required = false) Integer status,
                                                @RequestParam(required = false) Long projectId,
                                                @RequestParam(required = false) Long internalOwnerId,
                                                @RequestParam(required = false) Boolean unboundOnly,
                                                @RequestParam(required = false) Boolean includeP0) {
        LambdaQueryWrapper<MktPromoter> qw = new LambdaQueryWrapper<MktPromoter>()
                .and(StringUtils.hasText(keyword), w -> w.like(MktPromoter::getName, keyword)
                        .or().like(MktPromoter::getPhone, keyword).or().eq(MktPromoter::getInviteCode, keyword))
                .eq(StringUtils.hasText(positionCode), MktPromoter::getPositionCode, positionCode)
                .ne(!Boolean.TRUE.equals(includeP0) && !"P0".equalsIgnoreCase(positionCode), MktPromoter::getPositionCode, "P0")
                .eq(status != null, MktPromoter::getStatus, status)
                .orderByDesc(MktPromoter::getId);
        if (directStaffService != null) {
            if (internalOwnerId != null) {
                List<Long> boundIds = directStaffService.boundPartnerIdsOf(internalOwnerId);
                if (boundIds.isEmpty()) {
                    return Result.ok(PageResult.of(0L, List.of()));
                }
                qw.in(MktPromoter::getId, boundIds);
            } else if (Boolean.TRUE.equals(unboundOnly)) {
                qw.in(MktPromoter::getPositionCode, List.of("P1", "P2", "P3", "P4"))
                  .ne(MktPromoter::getStatus, MktPromoterService.ST_EXITED);
                java.util.Set<Long> boundIds = directStaffService.allBoundExternalPartnerIds();
                if (!boundIds.isEmpty()) {
                    qw.notIn(MktPromoter::getId, boundIds);
                }
            }
        }
        IPage<MktPromoter> p = promoterMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return Result.ok(PageResult.of(p.getTotal(), toVos(p.getRecords())));
    }

    @Operation(summary = "详情")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{id}")
    public Result<PromoterVO> get(@PathVariable Long id) {
        MktPromoter p = promoterMapper.selectById(id);
        if (p == null) throw new BizException("伙伴不存在");
        return Result.ok(toVos(List.of(p)).get(0));
    }

    public record DeleteRequest(String reason) {}

    @Operation(summary = "管理员删除无业务关联的伙伴")
    @PreAuthorize("hasRole('admin')")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id, @RequestBody DeleteRequest body) {
        deletionService.delete(id, body == null ? null : body.reason());
        return Result.ok();
    }

    @GetMapping("/{id}/account")
    @PreAuthorize("hasAuthority('crm:marketing:account:audit')")
    public Result<Map<String, Object>> account(@PathVariable Long id) {
        return Result.ok(accountService.view(id, true));
    }

    public record AccountReview(Integer version, Boolean pass, String reason) {}
    @PostMapping("/{id}/account/review")
    @PreAuthorize("hasAuthority('crm:marketing:account:audit')")
    public Result<Void> reviewAccount(@PathVariable Long id, @RequestBody AccountReview body) {
        if (body.pass() == null) throw new BizException("请选择审核结果");
        accountService.review(id, body.version(), body.pass(), body.reason(),
                com.zhyq.park.common.config.MyMetaObjectHandler.currentOperator());
        return Result.ok();
    }

    @Operation(summary = "直属团队(一层)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{id}/team")
    public Result<List<PromoterVO>> team(@PathVariable Long id) {
        return Result.ok(toVos(promoterMapper.selectList(new LambdaQueryWrapper<MktPromoter>()
                .eq(MktPromoter::getParentId, id).ne(MktPromoter::getPositionCode, "P0").orderByDesc(MktPromoter::getId))));
    }

    /** 伙伴对外视图:剔除 openid/unionid/registerIp/deviceId 等登录与设备身份(最低角色可批量拉,不能外泄 PII)。 */
    public static record PromoterVO(Long id, String name, String phone, String avatar, String inviteCode, Long parentId,
                                    String path, String positionCode, LocalDateTime positionSince, Integer status,
                                    Integer isInternal, String agreementVersion, LocalDateTime agreedAt, Integer idVerified,
                                    LocalDateTime bindTime, LocalDateTime inviteDeadline, LocalDateTime lastLogin,
                                    String source, String remark, Long projectId, LocalDateTime createTime, boolean loginable,
                                    String staffTrack, String directGrade, Long internalOwnerId,
                                    String internalOwnerName, String internalOwnerGrade, String internalOwnerTrack) {
        static PromoterVO of(MktPromoter p, java.util.Set<Long> loginableIds,
                             com.zhyq.park.marketing.service.MktDirectStaffService.PromoterDirectMeta meta) {
            boolean loginable = (p.getPhone() != null && !p.getPhone().startsWith("p:")) || (p.getOpenid() != null && !p.getOpenid().isBlank())
                    || (loginableIds != null && loginableIds.contains(p.getId()));
            return new PromoterVO(p.getId(), p.getName(), p.jsonPhone(), p.getAvatar(), p.getInviteCode(), p.getParentId(),
                    p.getPath(), p.getPositionCode(), p.getPositionSince(), p.getStatus(), p.getIsInternal(),
                    p.getAgreementVersion(), p.getAgreedAt(), p.getIdVerified(), p.getBindTime(), p.getInviteDeadline(),
                    p.getLastLogin(), p.getSource(), p.getRemark(), p.getProjectId(), p.getCreateTime(), loginable,
                    meta == null ? null : meta.staffTrack(),
                    meta == null ? null : meta.directGrade(),
                    meta == null ? null : meta.internalOwnerId(),
                    meta == null ? null : meta.internalOwnerName(),
                    meta == null ? null : meta.internalOwnerGrade(),
                    meta == null ? null : meta.internalOwnerTrack());
        }
    }

    private java.util.List<PromoterVO> toVos(java.util.List<MktPromoter> rows) {
        if (rows == null || rows.isEmpty()) return List.of();
        java.util.Set<Long> ids;
        try {
            ids = promoterService.loginableIds(rows);
        } catch (Exception ignored) {
            ids = java.util.Set.of();
        }
        Map<Long, com.zhyq.park.marketing.service.MktDirectStaffService.PromoterDirectMeta> metaMap = Map.of();
        if (directStaffService != null) {
            try {
                metaMap = directStaffService.loadDirectMetaMap(rows.stream().map(MktPromoter::getId).toList());
            } catch (Exception ignored) {
                metaMap = Map.of();
            }
        }
        final java.util.Set<Long> loginIds = ids;
        final Map<Long, com.zhyq.park.marketing.service.MktDirectStaffService.PromoterDirectMeta> finalMeta = metaMap;
        return rows.stream().map(p -> PromoterVO.of(p, loginIds, finalMeta.get(p.getId()))).collect(java.util.stream.Collectors.toList());
    }

    @Operation(summary = "推荐的客户")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{id}/customers")
    public Result<PageResult<Customer>> customers(@PathVariable Long id, @RequestParam(defaultValue = "1") int pageNo,
                                                  @RequestParam(defaultValue = "10") int pageSize) {
        IPage<Customer> p = customerMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<Customer>().eq(Customer::getReferrerId, id).orderByDesc(Customer::getId));
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "成交的计佣订单")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{id}/orders")
    public Result<PageResult<MktReferralOrder>> orders(@PathVariable Long id, @RequestParam(defaultValue = "1") int pageNo,
                                                       @RequestParam(defaultValue = "10") int pageSize) {
        IPage<MktReferralOrder> p = orderMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<MktReferralOrder>().eq(MktReferralOrder::getPromoterId, id).orderByDesc(MktReferralOrder::getId));
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "佣金流水(作为收款人)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{id}/commissions")
    public Result<PageResult<MktPromoterCommission>> commissions(@PathVariable Long id, @RequestParam(defaultValue = "1") int pageNo,
                                                                 @RequestParam(defaultValue = "10") int pageSize) {
        IPage<MktPromoterCommission> p = commissionMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<MktPromoterCommission>().eq(MktPromoterCommission::getPromoterId, id).orderByDesc(MktPromoterCommission::getId));
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "提现单")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{id}/withdrawals")
    public Result<PageResult<MktWithdrawal>> withdrawals(@PathVariable Long id, @RequestParam(defaultValue = "1") int pageNo,
                                                         @RequestParam(defaultValue = "10") int pageSize) {
        IPage<MktWithdrawal> p = withdrawalMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<MktWithdrawal>().eq(MktWithdrawal::getPromoterId, id).orderByDesc(MktWithdrawal::getId));
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "岗位变更史")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/{id}/history")
    public Result<List<MktPositionHistory>> history(@PathVariable Long id) {
        return Result.ok(historyMapper.selectList(new LambdaQueryWrapper<MktPositionHistory>()
                .eq(MktPositionHistory::getPromoterId, id).orderByDesc(MktPositionHistory::getId)));
    }

    @Data
    public static class ManualReq {
        private String name;
        private String phone;
        private String parentInviteCode;
        private String positionCode;
        private String remark;
        private Long projectId;
        /** 归口直营管理 ID（P1–P4 必选：在职的直营经理 M1–M5 或直营业务 D1–D5）。 */
        private Long internalOwnerId;
    }

    @Operation(summary = "后台手工录入伙伴(P1-P4 必绑直营管理)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/manual")
    @Transactional
    public Result<MktPromoter> manual(@RequestBody ManualReq req) {
        String effectiveCode = StringUtils.hasText(req.getPositionCode())
                ? req.getPositionCode().trim().toUpperCase() : "P1";
        if ("P0".equals(effectiveCode)) {
            throw new BizException("驻仓客户经理 P0 归属云仓模块管理，请前往「云仓管理 → 驻仓P0」新增与维护");
        }
        if (directStaffService != null
                && com.zhyq.park.marketing.service.MktDirectStaffService.isExternalPCode(effectiveCode)) {
            if (req.getInternalOwnerId() == null) {
                throw new BizException("每一位 P1–P4 伙伴必须绑定一名直营管理人员（直营经理 M1–M5 或直营业务 D1–D5）");
            }
            directStaffService.requireActiveDirectStaff(req.getInternalOwnerId());
        }
        MktPromoter p = new MktPromoter();
        p.setName(req.getName());
        p.setPhone(req.getPhone());
        p.setPositionCode(effectiveCode);
        p.setRemark(req.getRemark());
        p.setProjectId(req.getProjectId());
        // 登录成员必须填手机号；不登录成员留空手机号，只作记录/分佣对象。
        MktPromoter created = (req.getPhone() == null || req.getPhone().isBlank())
                ? promoterService.registerManaged(p, req.getParentInviteCode())
                : promoterService.register(p, req.getParentInviteCode(), "admin");
        if (directStaffService != null && req.getInternalOwnerId() != null
                && com.zhyq.park.marketing.service.MktDirectStaffService.isExternalPCode(created.getPositionCode())) {
            directStaffService.bindDirectOwner(created.getId(), req.getInternalOwnerId(), "后台录入伙伴时初始绑定直营管理");
        }
        return Result.ok(created);
    }

    @Operation(summary = "后台为 P1-P4 伙伴绑定或更换归口直营管理")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/direct-owner")
    public Result<Void> bindDirectOwner(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        if (directStaffService == null) throw new BizException("直营管理服务未就绪");
        Object oid = body == null ? null : body.get("directOwnerId");
        if (oid == null && body != null) oid = body.get("internalOwnerId");
        Long ownerId = oid == null ? null : Long.valueOf(oid.toString());
        String reason = body == null || body.get("reason") == null ? null : body.get("reason").toString();
        directStaffService.bindDirectOwner(id, ownerId, reason);
        return Result.ok();
    }

    @Operation(summary = "审核(待审核 → 正常 / 拒绝)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:audit')")
    @PostMapping("/{id}/audit")
    public Result<Void> audit(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        boolean pass = Boolean.TRUE.equals(body.get("pass"));
        promoterService.audit(id, pass, (String) body.get("reason"));
        return Result.ok();
    }

    @Operation(summary = "手动调岗(写原因,90 天内不自动降级)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/position")
    public Result<Void> position(@PathVariable Long id, @RequestBody Map<String, String> body) {
        reviewService.changeManually(id, body.get("code"), body.get("reason"));
        return Result.ok();
    }

    @Operation(summary = "改上级(整棵子树 path 一起改)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/parent")
    public Result<Void> parent(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Object pid = body.get("parentId");
        Long parentId = pid == null ? null : Long.valueOf(pid.toString());
        promoterService.changeParent(id, parentId, (String) body.get("reason"));
        return Result.ok();
    }

    @Operation(summary = "冻结")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/freeze")
    public Result<Void> freeze(@PathVariable Long id, @RequestBody Map<String, String> body) {
        promoterService.freeze(id, body.get("reason"));
        return Result.ok();
    }

    @Operation(summary = "解冻")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/unfreeze")
    public Result<Void> unfreeze(@PathVariable Long id) {
        promoterService.unfreeze(id);
        return Result.ok();
    }

    @Operation(summary = "退出(正常退网下级上移 / 违纪BANNED冲销未发)")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/exit")
    public Result<Void> exit(@PathVariable Long id, @RequestBody Map<String, String> body) {
        boolean banned = body != null && ("BANNED".equalsIgnoreCase(body.get("exitType"))
                || "true".equalsIgnoreCase(body.get("banned")));
        promoterService.exit(id, body == null ? null : body.get("reason"), banned);
        return Result.ok();
    }

    @Operation(summary = "重置邀请码")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/reset-invite")
    public Result<String> resetInvite(@PathVariable Long id) {
        return Result.ok(promoterService.resetInvite(id));
    }

    @Operation(summary = "伙伴达标升级进度看板（V3.1 第三章 P1→P2→P3→P4）")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:query')")
    @GetMapping("/promotion-board")
    public Result<List<MktPositionReviewService.PromotionProgressVO>> promotionBoard() {
        return Result.ok(reviewService.listPromotionBoard());
    }

    @Operation(summary = "对单个伙伴立即执行达标升级检测")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/review-promote")
    public Result<Map<String, Object>> reviewPromote(@PathVariable Long id) {
        return Result.ok(reviewService.reviewPromoterDetail(id));
    }

    @Operation(summary = "后台授牌独立建制 P4 招商事业部（绑定单层原孵化 mentor_p4_id 与归口直营）")
    @PreAuthorize("hasAuthority('crm:marketing:promoter:edit')")
    @PostMapping("/{id}/grant-p4")
    public Result<Void> grantIndependentP4(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        int clients = body.get("performingClients") == null ? 0 : Integer.parseInt(String.valueOf(body.get("performingClients")));
        long orders90d = body.get("rolling90dOrders") == null ? 0L : Long.parseLong(String.valueOf(body.get("rolling90dOrders")));
        Long mentorP4Id = body.get("directMentorP4Id") == null || String.valueOf(body.get("directMentorP4Id")).isBlank()
                ? null : Long.valueOf(String.valueOf(body.get("directMentorP4Id")));
        Long internalOwnerId = body.get("internalOwnerId") == null || String.valueOf(body.get("internalOwnerId")).isBlank()
                ? null : Long.valueOf(String.valueOf(body.get("internalOwnerId")));
        String note = body.get("charterNote") == null ? null : String.valueOf(body.get("charterNote"));
        reviewService.grantIndependentP4Charter(id, clients, orders90d, mentorP4Id, internalOwnerId, note);
        return Result.ok();
    }
}
