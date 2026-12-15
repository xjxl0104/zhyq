package com.zhyq.park.parkapp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.acc.entity.AccParking;
import com.zhyq.park.acc.entity.AccVisitor;
import com.zhyq.park.acc.mapper.AccParkingMapper;
import com.zhyq.park.acc.mapper.AccVisitorMapper;
import com.zhyq.park.acc.service.AccParkingService;
import com.zhyq.park.acc.service.AccVisitorService;
import com.zhyq.park.common.config.MyMetaObjectHandler;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.finance.entity.Bill;
import com.zhyq.park.finance.mapper.BillMapper;
import com.zhyq.park.hui.entity.Decoration;
import com.zhyq.park.hui.entity.Pass;
import com.zhyq.park.hui.mapper.DecorationMapper;
import com.zhyq.park.hui.mapper.PassMapper;
import com.zhyq.park.iot.entity.Alarm;
import com.zhyq.park.iot.entity.Device;
import com.zhyq.park.iot.mapper.AlarmMapper;
import com.zhyq.park.iot.mapper.DeviceMapper;
import com.zhyq.park.marketing.password.ClientAddressResolver;
import com.zhyq.park.property.entity.WorkOrder;
import com.zhyq.park.property.mapper.WorkOrderMapper;
import com.zhyq.park.property.service.WorkOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * 园区服务小程序接口（/api/pk/v1）。
 * 物业员工按后台账号已有授权查看、操作；租户只能看到和操作本企业的数据。
 */
@Tag(name = "园区服务小程序")
@RestController
@RequestMapping("/pk/v1")
@RequiredArgsConstructor
public class ParkAppController {
    private static final List<Integer> ALARM_OPEN = List.of(1, 2, 3);
    private static final List<Integer> BILL_VISIBLE = List.of(3, 4, 5, 6);
    private static final List<Integer> BILL_UNPAID = List.of(3, 4, 6);

    private final ParkAppAuthService auth;
    private final ParkAppContext context;
    private final ParkAppService service;
    private final ClientAddressResolver clientAddresses;
    private final AccParkingMapper parking;
    private final AccParkingService parkingService;
    private final AccVisitorMapper visitors;
    private final AccVisitorService visitorService;
    private final DeviceMapper devices;
    private final AlarmMapper alarms;
    private final WorkOrderMapper workOrders;
    private final WorkOrderService workOrderService;
    private final BillMapper bills;
    private final DecorationMapper decorations;
    private final PassMapper passes;

    @Operation(summary = "微信手机号登录（匹配后台已登记的员工或租户档案）")
    @PostMapping("/auth/quick-login")
    public Result<Map<String, Object>> login(@RequestBody ParkAppAuthService.Request body, HttpServletRequest request) {
        return Result.ok(auth.login(body, clientAddresses.resolve(request)));
    }

    @Operation(summary = "账号密码登录（物业员工，使用 dipark.tech 后台账号）")
    @PostMapping("/auth/password-login")
    public Result<Map<String, Object>> passwordLogin(@RequestBody ParkAppAuthService.PasswordRequest body, HttpServletRequest request) {
        return Result.ok(auth.passwordLogin(body, clientAddresses.resolve(request)));
    }

    @Operation(summary = "当前身份与可用功能")
    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        return Result.ok(context.current().view());
    }

    @Operation(summary = "首页概览")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        var me = context.current();
        LocalDateTime today = LocalDate.now().atStartOfDay();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("me", me.view());
        m.put("inPark", parking.selectCount(new LambdaQueryWrapper<AccParking>().eq(AccParking::getStatus, 1)));
        m.put("todayVehicles", parking.selectCount(new LambdaQueryWrapper<AccParking>().ge(AccParking::getEnterTime, today)));
        m.put("activeOrders", workOrders.selectCount(orderScope(me).in(WorkOrder::getStatus, WorkOrderService.ST_OPEN)));
        if (me.caps().iot()) {
            m.putAll(deviceSummary());
            List<Alarm> open = openAlarms(3);
            m.put("pendingAlarms", alarms.selectCount(openAlarmQuery()));
            m.put("alarms", open.stream().map(this::alarmView).toList());
        }
        if (me.caps().vehicles()) {
            m.put("vehicles", parking.selectList(new LambdaQueryWrapper<AccParking>().orderByDesc(AccParking::getId).last("limit 3"))
                    .stream().map(ParkAppController::vehicleView).toList());
        }
        return Result.ok(m);
    }

    // ---------------- 物联 ----------------

    @Operation(summary = "物联设备与告警（需后台告警查看权限）")
    @GetMapping("/iot")
    public Result<Map<String, Object>> iot() {
        var me = context.current();
        if (!me.caps().iot()) throw forbidden();
        Map<String, Object> m = new LinkedHashMap<>(deviceSummary());
        List<Device> all = devices.selectList(new LambdaQueryWrapper<Device>().orderByAsc(Device::getCategory)
                .orderByAsc(Device::getCode).last("limit 300"));
        Map<String, int[]> byCategory = new LinkedHashMap<>();
        for (Device d : all) {
            int[] c = byCategory.computeIfAbsent(StringUtils.hasText(d.getCategory()) ? d.getCategory() : "其他", k -> new int[2]);
            c[0]++;
            if (Integer.valueOf(1).equals(d.getStatus())) c[1]++;
        }
        m.put("categories", byCategory.entrySet().stream()
                .map(e -> Map.of("name", e.getKey(), "total", e.getValue()[0], "online", e.getValue()[1])).toList());
        m.put("devices", all.stream().map(d -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", d.getId()); v.put("code", d.getCode()); v.put("name", d.getName());
            v.put("category", d.getCategory()); v.put("location", d.getLocation()); v.put("status", d.getStatus());
            return v;
        }).toList());
        m.put("alarms", openAlarms(30).stream().map(this::alarmView).toList());
        return Result.ok(m);
    }

    @Operation(summary = "告警一键派单（确认告警并生成待派单工单）")
    @PostMapping("/alarms/{id}/dispatch")
    public Result<Map<String, Object>> dispatch(@PathVariable Long id) {
        var me = context.current();
        if (!me.caps().dispatch()) throw forbidden();
        return Result.ok(service.dispatchAlarm(me, id));
    }

    // ---------------- 车辆与访客 ----------------

    @Operation(summary = "车辆进出记录（需后台停车查看权限）")
    @GetMapping("/vehicles")
    public Result<List<Map<String, Object>>> vehicles(@RequestParam(required = false) Integer status) {
        var me = context.current();
        if (!me.caps().vehicles()) throw forbidden();
        return Result.ok(parking.selectList(new LambdaQueryWrapper<AccParking>()
                        .eq(status != null, AccParking::getStatus, status).orderByDesc(AccParking::getId).last("limit 50"))
                .stream().map(ParkAppController::vehicleView).toList());
    }

    @Operation(summary = "车辆入场登记")
    @PostMapping("/vehicles")
    public Result<Map<String, Object>> enter(@RequestBody Map<String, Object> body) {
        var me = context.current();
        if (!me.caps().vehicleEnter()) throw forbidden();
        String plate = plate(ParkAppService.text(body, "plateNo", 16));
        if (plate == null) throw new BizException("请填写正确的车牌号");
        String ownerType = ParkAppService.text(body, "ownerType", 16);
        Long id = parkingService.enter(plate, ownerType);
        return Result.ok(vehicleView(parking.selectById(id)));
    }

    @Operation(summary = "车辆离场核销（试算停车费）")
    @PostMapping("/vehicles/{id}/leave")
    public Result<Map<String, Object>> leave(@PathVariable Long id) {
        var me = context.current();
        if (!me.caps().vehicleLeave()) throw forbidden();
        return Result.ok(vehicleView(parkingService.leave(id)));
    }

    @Operation(summary = "访客预约记录：员工看全部（需权限），租户只看本企业")
    @GetMapping("/visitors")
    public Result<List<Map<String, Object>>> visitors() {
        var me = context.current();
        return Result.ok(visitors.selectList(visitorScope(me).orderByDesc(AccVisitor::getId).last("limit 50"))
                .stream().map(v -> visitorView(me, v)).toList());
    }

    @Operation(summary = "新增访客/车辆预约")
    @PostMapping("/visitors")
    public Result<Map<String, Object>> reserve(@RequestBody Map<String, Object> body) {
        var me = context.current();
        if (!me.caps().visitorReserve()) throw forbidden();
        AccVisitor v = new AccVisitor();
        v.setName(ParkAppService.text(body, "name", 32));
        String phone = ParkAppService.text(body, "phone", 20);
        if (phone != null && !phone.matches("^1\\d{10}$")) throw new BizException("请填写 11 位手机号");
        v.setPhone(phone);
        String plateNo = ParkAppService.text(body, "plateNo", 16);
        if (plateNo != null && plate(plateNo) == null) throw new BizException("请填写正确的车牌号");
        v.setPlateNo(plate(plateNo));
        v.setRemark(ParkAppService.text(body, "remark", 200));
        v.setVisitTime(dateTime(ParkAppService.text(body, "visitTime", 20)));
        if (v.getVisitTime() != null && v.getVisitTime().isBefore(LocalDate.now().atStartOfDay()))
            throw new BizException("预约时间不能早于今天");
        // 租户只能以本企业名义预约，不能替其他企业登记访客。
        v.setHostUser(me.staff() ? Objects.requireNonNullElse(ParkAppService.text(body, "host", 64), "园区物业") : hostName(me));
        Long id = visitorService.reserve(v);
        return Result.ok(visitorView(me, visitors.selectById(id)));
    }

    @Operation(summary = "访客签到 / 离场 / 取消")
    @PostMapping("/visitors/{id}/{action}")
    public Result<Void> visitorAction(@PathVariable Long id, @PathVariable String action) {
        var me = context.current();
        AccVisitor v = visitors.selectById(id);
        if (v == null || !visible(me, v)) throw new BizException(404, "预约不存在");
        if (me.caps().readOnly()) throw new BizException(403, "审核演示账号为只读");
        switch (action) {
            case "checkin" -> { if (!me.caps().visitorOps()) throw forbidden(); visitorService.checkin(id); }
            case "leave" -> { if (!me.caps().visitorOps()) throw forbidden(); visitorService.leave(id); }
            case "cancel" -> visitorService.cancel(id);
            default -> throw new BizException(404, "不支持的操作");
        }
        return Result.ok();
    }

    // ---------------- 物业 ----------------

    @Operation(summary = "工单：员工看进行中的全部工单（需权限），租户看本企业报修")
    @GetMapping("/workorders")
    public Result<List<Map<String, Object>>> workorders() {
        var me = context.current();
        var q = orderScope(me);
        if (me.staff()) q.in(WorkOrder::getStatus, WorkOrderService.ST_OPEN);
        return Result.ok(workOrders.selectList(q.orderByDesc(WorkOrder::getId).last("limit 50"))
                .stream().map(w -> orderView(me, w)).toList());
    }

    @Operation(summary = "提交报修")
    @PostMapping("/repairs")
    public Result<Map<String, Object>> repair(@RequestBody Map<String, Object> body) {
        return Result.ok(service.repair(context.current(), body));
    }

    @Operation(summary = "工单验收：租户验收本企业报修，员工需后台验收权限")
    @PostMapping("/workorders/{id}/verify")
    public Result<Void> verify(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        var me = context.current();
        WorkOrder wo = workOrders.selectOne(orderScope(me).eq(WorkOrder::getId, id));
        if (wo == null || !canVerify(me, wo)) throw forbidden();
        Integer score = null;
        if (body != null && body.get("score") != null) {
            try { score = Integer.valueOf(String.valueOf(body.get("score"))); }
            catch (NumberFormatException e) { throw new BizException("评分格式错误"); }
        }
        workOrderService.verify(id, me.name(), score, null);
        return Result.ok();
    }

    public record FinishRequest(String content, List<Long> photoIds) {}

    @Operation(summary = "一线员工处理派给自己的工单：接单 / 到场 / 完工（完工须带现场照片）")
    @PostMapping("/workorders/{id}/{action:accept|arrive|finish}")
    public Result<Map<String, Object>> handle(@PathVariable Long id, @PathVariable String action,
                                              @RequestBody(required = false) FinishRequest body) {
        var me = context.current();
        if (!me.caps().workorderHandle()) throw forbidden();
        WorkOrder wo = workOrders.selectOne(orderScope(me).eq(WorkOrder::getId, id));
        if (wo == null) throw new BizException(404, "工单不存在");
        if (!isAssignee(me, wo)) throw new BizException(403, "只能处理派给自己的工单");
        switch (action) {
            case "accept" -> workOrderService.accept(id, me.name());
            case "arrive" -> workOrderService.arrive(id, me.name());
            default -> {
                String content = body == null || body.content() == null ? null
                        : ParkAppService.text(Map.of("content", body.content()), "content", 500);
                // 照片由当前登录主体上传（create_by = pk_staff:id），完工时按同一主体校验并关联。
                workOrderService.finish(id, MyMetaObjectHandler.currentOperator(), content, null,
                        body == null ? null : body.photoIds());
            }
        }
        return Result.ok(orderView(me, workOrders.selectById(id)));
    }

    @Operation(summary = "装修 / 动火 / 物品放行申请记录")
    @GetMapping("/applications")
    public Result<List<Map<String, Object>>> applications() {
        var me = context.current();
        if (me.staff() && !me.caps().applicationsAll()) return Result.ok(List.of());
        var dq = new LambdaQueryWrapper<Decoration>().orderByDesc(Decoration::getId).last("limit 20");
        var pq = new LambdaQueryWrapper<Pass>().orderByDesc(Pass::getId).last("limit 20");
        if (me.staff()) { dq.eq(Decoration::getStatus, 1); pq.eq(Pass::getStatus, 1); }
        else {
            dq.eq(Decoration::getTenantRefId, me.tenantId()); pq.eq(Pass::getTenantRefId, me.tenantId());
            if (me.ownRecordsOnly()) { dq.eq(Decoration::getCreateBy, me.subject()); pq.eq(Pass::getCreateBy, me.subject()); }
        }
        boolean showDecorations = !me.staff() || me.caps().decorationAll();
        boolean showPasses = !me.staff() || me.caps().passAll();
        List<Map<String, Object>> list = new ArrayList<>();
        String[] decorationStatus = {"", "待审批", "施工中", "已完工", "已驳回"};
        for (Decoration d : showDecorations ? decorations.selectList(dq) : List.<Decoration>of()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", "d" + d.getId()); m.put("no", d.getApplyNo());
            m.put("type", "HOT_WORK".equals(d.getApplyType()) ? "动火作业" : "装修报批");
            m.put("content", d.getScope()); m.put("area", d.getWorkArea()); m.put("org", d.getApplicantUnit());
            m.put("date", d.getStartDate() == null ? null : d.getStartDate() + (d.getEndDate() == null ? "" : " 至 " + d.getEndDate()));
            m.put("status", label(decorationStatus, d.getStatus())); m.put("pending", Integer.valueOf(1).equals(d.getStatus()));
            m.put("createTime", d.getCreateTime());
            list.add(m);
        }
        String[] passStatus = {"", "待核验", "已放行", "已失效"};
        for (Pass p : showPasses ? passes.selectList(pq) : List.<Pass>of()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", "p" + p.getId()); m.put("no", p.getPassNo()); m.put("type", "物品放行");
            m.put("content", p.getItem() + (p.getQty() == null ? "" : " × " + p.getQty()));
            m.put("area", p.getPlateNo()); m.put("org", p.getCarrier());
            m.put("date", p.getValidUntil() == null ? null : p.getValidUntil().toLocalDate() + " 前有效");
            m.put("status", label(passStatus, p.getStatus())); m.put("pending", Integer.valueOf(1).equals(p.getStatus()));
            m.put("createTime", p.getCreateTime());
            list.add(m);
        }
        list.sort(Comparator.comparing((Map<String, Object> m) -> (LocalDateTime) m.get("createTime"),
                Comparator.nullsLast(Comparator.reverseOrder())));
        return Result.ok(list);
    }

    @Operation(summary = "提交装修 / 动火 / 物品放行申请")
    @PostMapping("/applications")
    public Result<Map<String, Object>> apply(@RequestBody Map<String, Object> body) {
        var me = context.current();
        if (me.staff()) {
            // 员工代办申请须有对应审批菜单权限，与后台新建同类单据的口径一致。
            if (!"pass".equals(String.valueOf(body.get("type"))) || !me.caps().passAll()) throw forbidden();
        }
        return Result.ok(service.apply(me, body));
    }

    @Operation(summary = "账单：租户看本企业账单，员工看全园待收汇总（需账单查看权限）")
    @GetMapping("/bills")
    public Result<Map<String, Object>> bills() {
        var me = context.current();
        if (!me.caps().bills()) throw forbidden();
        // 汇总用 SQL 聚合，不受列表条数限制。
        var sum = new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<Bill>()
                .select("coalesce(sum(greatest(coalesce(amount,0) + coalesce(late_fee,0) - coalesce(paid_amount,0), 0)), 0) as unpaid",
                        "count(*) as cnt", "coalesce(sum(case when status = 6 then 1 else 0 end), 0) as overdue")
                .eq("direction", 1).in("status", BILL_UNPAID)
                .eq(!me.staff(), "tenant_ref_id", me.tenantId());
        Map<String, Object> agg = bills.selectMaps(sum).stream().findFirst().orElse(Map.of());
        var q = new LambdaQueryWrapper<Bill>().eq(Bill::getDirection, 1);
        // 员工看待收账单（按到期日）；租户看本企业已出账账单，未结清的排在前面。
        if (me.staff()) q.in(Bill::getStatus, BILL_UNPAID).orderByAsc(Bill::getDueDate);
        else q.in(Bill::getStatus, BILL_VISIBLE).eq(Bill::getTenantRefId, me.tenantId())
                .last("order by (status = 5), period_start desc, id desc limit 50");
        if (me.staff()) q.last("limit 50");
        List<Bill> list = bills.selectList(q);
        String[] statusLabel = {"", "草稿", "待审核", "待缴", "部分缴纳", "已结清", "逾期"};
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("unpaid", agg.getOrDefault("unpaid", BigDecimal.ZERO));
        m.put("unpaidCount", agg.getOrDefault("cnt", 0));
        m.put("overdue", agg.getOrDefault("overdue", 0));
        m.put("bills", list.stream().map(b -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", b.getId()); v.put("code", b.getCode()); v.put("tenantName", b.getTenantName());
            v.put("feeType", b.getFeeType()); v.put("periodStart", b.getPeriodStart()); v.put("periodEnd", b.getPeriodEnd());
            v.put("dueDate", b.getDueDate()); v.put("amount", b.getAmount()); v.put("paidAmount", b.getPaidAmount());
            v.put("lateFee", b.getLateFee()); v.put("outstanding", outstanding(b));
            v.put("status", b.getStatus()); v.put("statusLabel", label(statusLabel, b.getStatus()));
            return v;
        }).toList());
        return Result.ok(m);
    }

    // ---------------- helpers ----------------

    private Map<String, Object> deviceSummary() {
        long total = devices.selectCount(new LambdaQueryWrapper<Device>().notIn(Device::getStatus, 0, 5));
        long online = devices.selectCount(new LambdaQueryWrapper<Device>().eq(Device::getStatus, 1));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deviceTotal", total);
        m.put("deviceOnline", online);
        m.put("onlineRate", total == 0 ? null : Math.round(online * 1000.0 / total) / 10.0);
        return m;
    }

    private LambdaQueryWrapper<Alarm> openAlarmQuery() {
        return new LambdaQueryWrapper<Alarm>().isNotNull(Alarm::getActive).in(Alarm::getStatus, ALARM_OPEN);
    }

    private List<Alarm> openAlarms(int limit) {
        return alarms.selectList(openAlarmQuery().orderByDesc(Alarm::getLevel).orderByDesc(Alarm::getId).last("limit " + limit));
    }

    private Map<String, Object> alarmView(Alarm a) {
        Device d = a.getDeviceId() == null ? null : devices.selectById(a.getDeviceId());
        WorkOrder wo = workOrders.selectOne(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getSourceAlarmId, a.getId()).last("limit 1"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId()); m.put("type", a.getAlarmType()); m.put("level", a.getLevel());
        m.put("status", a.getStatus()); m.put("content", a.getContent());
        m.put("location", StringUtils.hasText(a.getLocation()) ? a.getLocation() : d == null ? null : d.getLocation());
        m.put("deviceName", d == null ? null : d.getName()); m.put("deviceCode", d == null ? null : d.getCode());
        m.put("time", a.getLastTime() != null ? a.getLastTime() : a.getAlarmTime());
        m.put("count", a.getOccurCount());
        m.put("orderCode", wo == null ? null : wo.getCode());
        return m;
    }

    private static Map<String, Object> vehicleView(AccParking p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId()); m.put("plateNo", p.getPlateNo()); m.put("ownerType", p.getOwnerType());
        m.put("enterTime", p.getEnterTime()); m.put("leaveTime", p.getLeaveTime()); m.put("fee", p.getFee());
        m.put("status", p.getStatus());
        return m;
    }

    private LambdaQueryWrapper<AccVisitor> visitorScope(ParkAppContext.Me me) {
        var q = new LambdaQueryWrapper<AccVisitor>();
        if (!me.staff()) q.eq(AccVisitor::getHostUser, hostName(me));
        else if (!me.caps().visitorsAll()) q.eq(AccVisitor::getCreateBy, me.subject());
        return q;
    }

    private boolean visible(ParkAppContext.Me me, AccVisitor v) {
        if (!me.staff()) return Objects.equals(v.getHostUser(), hostName(me));
        return me.caps().visitorsAll() || Objects.equals(v.getCreateBy(), me.subject());
    }

    /** acc_visitor.host_user 为 VARCHAR(64)：租户预约以企业名称（截到 64 字）作为被访方。 */
    private static String hostName(ParkAppContext.Me me) {
        String n = me.tenantName() == null ? "" : me.tenantName().trim();
        return n.length() > 64 ? n.substring(0, 64) : n;
    }

    private static Map<String, Object> visitorView(ParkAppContext.Me me, AccVisitor v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.getId()); m.put("name", v.getName()); m.put("plateNo", v.getPlateNo());
        m.put("phone", v.getPhone() == null || v.getPhone().length() != 11 ? v.getPhone()
                : v.getPhone().substring(0, 3) + "****" + v.getPhone().substring(7));
        m.put("host", v.getHostUser()); m.put("visitTime", v.getVisitTime()); m.put("status", v.getStatus());
        m.put("remark", v.getRemark());
        m.put("canOperate", me.caps().visitorOps());
        return m;
    }

    LambdaQueryWrapper<WorkOrder> orderScope(ParkAppContext.Me me) {
        var q = new LambdaQueryWrapper<WorkOrder>();
        if (!me.staff()) {
            q.eq(WorkOrder::getTenantRefId, me.tenantId());
            if (me.ownRecordsOnly()) q.eq(WorkOrder::getCreateBy, me.subject());
        } else if (!me.caps().workordersAll()) {
            // 没有全部工单查看权限的一线员工：看自己提交的和派给自己的。
            q.and(w -> w.eq(WorkOrder::getCreateBy, me.subject())
                    .or(StringUtils.hasText(me.username()), x -> x.eq(WorkOrder::getAssignee, me.username())));
        }
        return q;
    }

    private boolean canVerify(ParkAppContext.Me me, WorkOrder w) {
        if (!Integer.valueOf(WorkOrderService.ST_PENDING_VERIFY).equals(w.getStatus())) return false;
        if (me.staff()) return me.caps().workorderVerify();
        return Objects.equals(w.getTenantRefId(), me.tenantId())
                && (!me.ownRecordsOnly() || Objects.equals(w.getCreateBy(), me.subject()));
    }

    Map<String, Object> orderView(ParkAppContext.Me me, WorkOrder w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", w.getId()); m.put("code", w.getCode()); m.put("title", w.getTitle());
        m.put("location", w.getLocation()); m.put("status", w.getStatus()); m.put("urgency", w.getUrgency());
        m.put("assignee", w.getAssignee()); m.put("orderType", w.getOrderType());
        m.put("reporter", StringUtils.hasText(w.getTenantName()) ? w.getTenantName() : w.getContact());
        m.put("createTime", w.getCreateTime()); m.put("finishTime", w.getFinishTime());
        m.put("canVerify", canVerify(me, w));
        boolean mine = isAssignee(me, w);
        boolean handle = mine && me.caps().workorderHandle();
        m.put("mine", mine);
        m.put("arrived", w.getArriveTime() != null);
        m.put("canAccept", handle && Integer.valueOf(WorkOrderService.ST_PENDING_ACCEPT).equals(w.getStatus()));
        m.put("canArrive", handle && Integer.valueOf(WorkOrderService.ST_PROCESSING).equals(w.getStatus()) && w.getArriveTime() == null);
        m.put("canFinish", handle && Integer.valueOf(WorkOrderService.ST_PROCESSING).equals(w.getStatus()));
        return m;
    }

    /** 工单处理人存的是后台账号（派单时选的 username）。 */
    static boolean isAssignee(ParkAppContext.Me me, WorkOrder w) {
        return me.staff() && StringUtils.hasText(me.username()) && me.username().equals(w.getAssignee());
    }

    private static BigDecimal outstanding(Bill b) {
        BigDecimal v = Objects.requireNonNullElse(b.getAmount(), BigDecimal.ZERO)
                .add(Objects.requireNonNullElse(b.getLateFee(), BigDecimal.ZERO))
                .subtract(Objects.requireNonNullElse(b.getPaidAmount(), BigDecimal.ZERO));
        return v.signum() < 0 ? BigDecimal.ZERO : v;
    }

    /** 车牌：去掉间隔点和空格后转大写，长度 7–8 位（含新能源与挂车）。 */
    static String plate(String raw) {
        if (raw == null) return null;
        String p = raw.replaceAll("[\\s·.•-]", "").toUpperCase(Locale.ROOT);
        return p.matches("^[\\u4e00-\\u9fa5][A-Z][A-Z0-9]{4,6}[A-Z0-9\\u4e00-\\u9fa5]?$") ? p : null;
    }

    private static LocalDateTime dateTime(String s) {
        if (s == null) return null;
        String v = s.replace(' ', 'T');
        if (v.length() == 10) v += "T09:00";
        try { return LocalDateTime.parse(v.length() == 16 ? v + ":00" : v); }
        catch (DateTimeParseException e) { throw new BizException("预约时间格式不正确"); }
    }

    private static String label(String[] labels, Integer status) {
        return status != null && status > 0 && status < labels.length ? labels[status] : "";
    }

    static BizException forbidden() { return new BizException(403, "当前账号没有该功能的权限，请联系物业管理员在后台开通"); }
}
