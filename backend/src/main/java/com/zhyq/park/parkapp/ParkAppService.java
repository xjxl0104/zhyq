package com.zhyq.park.parkapp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.event.DomainEvent;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.hui.controller.DecorationController;
import com.zhyq.park.hui.entity.Decoration;
import com.zhyq.park.hui.entity.Pass;
import com.zhyq.park.hui.mapper.DecorationMapper;
import com.zhyq.park.hui.mapper.PassMapper;
import com.zhyq.park.iot.entity.Alarm;
import com.zhyq.park.iot.entity.Device;
import com.zhyq.park.iot.mapper.AlarmMapper;
import com.zhyq.park.iot.mapper.DeviceMapper;
import com.zhyq.park.iot.service.AlarmService;
import com.zhyq.park.property.entity.WorkOrder;
import com.zhyq.park.property.mapper.WorkOrderMapper;
import com.zhyq.park.property.model.WorkOrderSource;
import com.zhyq.park.property.service.WorkOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** 园区服务小程序的写操作：报修建单、告警派单、装修/动火/放行申请。 */
@Service
@RequiredArgsConstructor
public class ParkAppService {
    private final WorkOrderMapper workOrders;
    private final AlarmMapper alarms;
    private final DeviceMapper devices;
    private final AlarmService alarmService;
    private final DecorationMapper decorations;
    private final DecorationController decorationNumbers;
    private final PassMapper passes;
    private final ApplicationEventPublisher events;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> repair(ParkAppContext.Me me, Map<String, Object> body) {
        if (me.caps().readOnly()) throw new BizException(403, "审核演示账号为只读，不能提交报修");
        String title = text(body, "title", 100);
        if (!StringUtils.hasText(title)) throw new BizException("请填写报修内容");
        WorkOrder wo = new WorkOrder();
        wo.setCode("WO" + System.currentTimeMillis() + ThreadLocalRandom.current().nextInt(10, 100));
        wo.setOrderType("报修");
        wo.setTitle(title);
        wo.setLocation(text(body, "location", 100));
        wo.setCategory(text(body, "category", 32));
        wo.setRemark(text(body, "remark", 500));
        wo.setUrgency("1".equals(String.valueOf(body.get("urgent"))) || Boolean.TRUE.equals(body.get("urgent")) ? 3 : 2); // 1低 2中 3高
        wo.setStatus(WorkOrderService.ST_PENDING_DISPATCH);
        wo.setSource("园区服务小程序");
        wo.setSourceType(WorkOrderSource.MANUAL);
        wo.setContact(me.name());
        wo.setContactPhone(me.phone());
        if (!me.staff()) {
            wo.setTenantRefId(me.tenantId());
            wo.setTenantName(me.tenantName());
            wo.setTenantContact(me.name());
            wo.setTenantContactPhone(me.phone());
        }
        workOrders.insert(wo);
        events.publishEvent(new DomainEvent.WorkOrderCreated(wo.getId(), wo.getOrderType(), null, LocalDateTime.now()));
        return Map.of("id", wo.getId(), "code", wo.getCode());
    }

    /** 告警一键派单：新建告警先确认，再生成待派单工单；同一告警只建一张单。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> dispatchAlarm(ParkAppContext.Me me, Long alarmId) {
        // 锁住告警行，避免连点或多人同时派单时重复建单（pm_work_order 无唯一约束兜底）。
        Alarm alarm = alarms.selectOne(new LambdaQueryWrapper<Alarm>().eq(Alarm::getId, alarmId).last("for update"));
        if (alarm == null) throw new BizException(404, "告警不存在");
        WorkOrder existing = workOrders.selectOne(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getSourceAlarmId, alarmId).last("limit 1"));
        if (existing != null) return Map.of("code", existing.getCode(), "created", false);
        if (alarm.getActive() == null) throw new BizException("告警已结束，无需派单");
        if (Integer.valueOf(1).equals(alarm.getStatus())) alarmService.confirm(alarmId);
        Device device = alarm.getDeviceId() == null ? null : devices.selectById(alarm.getDeviceId());
        String where = StringUtils.hasText(alarm.getLocation()) ? alarm.getLocation()
                : device != null && StringUtils.hasText(device.getLocation()) ? device.getLocation() : "";
        String what = StringUtils.hasText(alarm.getContent()) ? alarm.getContent()
                : StringUtils.hasText(alarm.getAlarmType()) ? alarm.getAlarmType() : "设备告警";
        WorkOrder wo = new WorkOrder();
        wo.setCode("WO-ALARM-" + alarmId);
        wo.setOrderType("告警");
        wo.setTitle(clip((where.isEmpty() ? "" : where + " · ") + what, 100));
        wo.setLocation(clip(where, 100));
        wo.setUrgency(alarm.getLevel() != null && alarm.getLevel() >= 1 && alarm.getLevel() <= 3 ? alarm.getLevel() : 2);
        wo.setSourceAlarmId(alarmId);
        wo.setSourceType(WorkOrderSource.ALARM);
        wo.setSourceId(alarmId);
        wo.setSource("园区服务小程序派单");
        wo.setStatus(WorkOrderService.ST_PENDING_DISPATCH);
        wo.setContact(me.name());
        wo.setContactPhone(me.phone());
        workOrders.insert(wo);
        events.publishEvent(new DomainEvent.WorkOrderCreated(wo.getId(), wo.getOrderType(), null, LocalDateTime.now()));
        return Map.of("code", wo.getCode(), "created", true);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> apply(ParkAppContext.Me me, Map<String, Object> body) {
        String type = String.valueOf(body.get("type"));
        String content = text(body, "content", 500);
        if (!StringUtils.hasText(content)) throw new BizException("请填写申请内容");
        LocalDate start = date(body, "startDate");
        LocalDate end = date(body, "endDate");
        if (start != null && end != null && end.isBefore(start)) throw new BizException("结束日期不能早于开始日期");
        if ("pass".equals(type)) {
            Pass pass = new Pass();
            pass.setPassNo("FX" + System.currentTimeMillis() + ThreadLocalRandom.current().nextInt(10, 100));
            pass.setItem(clip(content, 255)); // srv_pass.item VARCHAR(255)
            Object qty = body.get("qty");
            try { pass.setQty(qty == null || String.valueOf(qty).isBlank() ? null : Integer.valueOf(String.valueOf(qty))); }
            catch (NumberFormatException e) { throw new BizException("数量请填写整数"); }
            if (pass.getQty() != null && (pass.getQty() < 1 || pass.getQty() > 100000)) throw new BizException("数量不正确");
            pass.setCarrier(me.name());
            pass.setPhone(me.phone());
            pass.setPlateNo(text(body, "plateNo", 16));
            pass.setTenantRefId(me.tenantId());
            pass.setValidUntil((start != null ? start : LocalDate.now()).atTime(23, 59, 59));
            pass.setStatus(1);
            passes.insert(pass);
            return Map.of("id", pass.getId(), "no", pass.getPassNo());
        }
        if (!"decoration".equals(type) && !"hotwork".equals(type)) throw new BizException("申请类型不正确");
        // srv_decoration.tenant_ref_id 非空：装修/动火只能由租户提交，员工代办请在后台选择租户后录入。
        if (me.tenantId() == null) throw new BizException(403, "装修、动火申请需由入驻企业提交，员工代办请在后台录入");
        Decoration d = new Decoration();
        d.setApplyType("hotwork".equals(type) ? "HOT_WORK" : "DECORATION");
        d.setApplyDate(LocalDate.now());
        d.setApplyNo(decorationNumbers.nextNo(d.getApplyType(), d.getApplyDate()).getData());
        d.setApplicantUnit(me.staff() ? "园区物业" : me.tenantName());
        d.setWorkArea(text(body, "area", 100));
        d.setScope(content);
        d.setContact(me.name());
        d.setPhone(me.phone());
        d.setTenantRefId(me.tenantId());
        d.setStartDate(start);
        d.setEndDate(end);
        d.setStatus(1);
        decorations.insert(d);
        return Map.of("id", d.getId(), "no", d.getApplyNo());
    }

    static String text(Map<String, Object> body, String key, int max) {
        Object v = body == null ? null : body.get(key);
        if (v == null) return null;
        String s = String.valueOf(v).trim().replaceAll("[\\u0000-\\u001f\\u007f]", "");
        return s.isEmpty() ? null : clip(s, max);
    }

    private static String clip(String s, int max) { return s == null || s.length() <= max ? s : s.substring(0, max); }

    private static LocalDate date(Map<String, Object> body, String key) {
        String s = text(body, key, 10);
        if (s == null) return null;
        try { return LocalDate.parse(s); } catch (Exception e) { throw new BizException("日期格式不正确"); }
    }
}
