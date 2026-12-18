package com.zhyq.park.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffShift;
import com.zhyq.park.oa.entity.OaStaffShiftConfig;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftConfigMapper;
import com.zhyq.park.oa.mapper.OaStaffShiftMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.*;

/**
 * 园区运营员工信息与排班表服务。
 */
@Service
@RequiredArgsConstructor
public class OaStaffService {

    public static final Map<String, ShiftPreset> SHIFT_PRESETS = Map.ofEntries(
            Map.entry("MORNING", new ShiftPreset("MORNING", "早班", "07:00", "19:00")),
            Map.entry("NIGHT", new ShiftPreset("NIGHT", "晚班", "19:00", "07:00")),
            Map.entry("FLEX", new ShiftPreset("FLEX", "机动班", "09:00", "18:00")),
            Map.entry("DAY", new ShiftPreset("DAY", "白班", "08:30", "17:30")),
            Map.entry("EVENING", new ShiftPreset("EVENING", "中班", "15:00", "23:00")),
            Map.entry("REST", new ShiftPreset("REST", "休", "", "")),
            Map.entry("SICK", new ShiftPreset("SICK", "病假", "", "")),
            Map.entry("LEAVE", new ShiftPreset("LEAVE", "请假", "", "")),
            Map.entry("ONBOARD", new ShiftPreset("ONBOARD", "入职", "", "")),
            Map.entry("RESIGNED", new ShiftPreset("RESIGNED", "离职", "", ""))
    );

    public record ShiftPreset(String code, String name, String startTime, String endTime) {}

    public record ShiftSaveReq(
            Long staffId,
            LocalDate shiftDate,
            String shiftCode,
            String shiftName,
            String startTime,
            String endTime,
            String postArea,
            String remark
    ) {}

    public record BatchShiftReq(
            List<Long> staffIds,
            LocalDate startDate,
            LocalDate endDate,
            String shiftCode,
            String shiftName,
            String startTime,
            String endTime,
            String postArea,
            String remark
    ) {}

    public record CopyWeekReq(LocalDate targetWeekStart, Boolean overwrite) {}

    private final OaParkStaffMapper staffMapper;
    private final OaStaffShiftMapper shiftMapper;
    private final SysFileMapper sysFileMapper;
    @Autowired(required = false)
    private OaStaffShiftConfigMapper shiftConfigMapper;
    @Autowired(required = false)
    private OaStaffOrgService staffOrgService;

    public List<OaParkStaff> listStaff(String keyword, String unitName, String position, String workStatus) {
        LambdaQueryWrapper<OaParkStaff> qw = new LambdaQueryWrapper<OaParkStaff>()
                .eq(StringUtils.hasText(unitName), OaParkStaff::getUnitName, trim(unitName))
                .eq(StringUtils.hasText(position), OaParkStaff::getPosition, trim(position))
                .eq(StringUtils.hasText(workStatus), OaParkStaff::getWorkStatus, trim(workStatus))
                .orderByAsc(OaParkStaff::getId);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            qw.and(w -> w.like(OaParkStaff::getName, kw)
                    .or().like(OaParkStaff::getPhone, kw)
                    .or().like(OaParkStaff::getStaffNo, kw)
                    .or().like(OaParkStaff::getUnitName, kw)
                    .or().like(OaParkStaff::getPosition, kw)
                    .or().like(OaParkStaff::getIdCardNo, kw));
        }
        return staffMapper.selectList(qw);
    }

    @Transactional(rollbackFor = Exception.class)
    public OaParkStaff saveStaff(OaParkStaff req) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException("请填写员工姓名");
        }
        OaParkStaff entity = req.getId() != null ? staffMapper.selectById(req.getId()) : new OaParkStaff();
        if (entity == null) {
            throw new BizException("员工记录不存在");
        }
        entity.setName(req.getName().trim());
        entity.setGender(nvl(req.getGender()));
        entity.setUnitName(nvl(req.getUnitName()));
        entity.setDepartment(nvl(req.getDepartment()));
        entity.setPosition(nvl(req.getPosition()));
        entity.setPhone(nvl(req.getPhone()));
        entity.setEmergencyContact(nvl(req.getEmergencyContact()));
        entity.setEmergencyPhone(nvl(req.getEmergencyPhone()));
        entity.setIdCardNo(nvl(req.getIdCardNo()).toUpperCase(Locale.ROOT));
        entity.setIdCardFrontFileId(req.getIdCardFrontFileId());
        entity.setIdCardFrontUrl(nvl(req.getIdCardFrontUrl()));
        entity.setIdCardBackFileId(req.getIdCardBackFileId());
        entity.setIdCardBackUrl(nvl(req.getIdCardBackUrl()));
        entity.setNoCrimeFileId(req.getNoCrimeFileId());
        entity.setNoCrimeUrl(nvl(req.getNoCrimeUrl()));
        entity.setEntryDate(req.getEntryDate());
        entity.setEmploymentType(StringUtils.hasText(req.getEmploymentType()) ? req.getEmploymentType().trim() : "FULL_TIME");
        entity.setWorkStatus(StringUtils.hasText(req.getWorkStatus()) ? req.getWorkStatus().trim() : "ON_DUTY");
        entity.setRemark(nvl(req.getRemark()));

        if (StringUtils.hasText(req.getStaffNo())) {
            entity.setStaffNo(req.getStaffNo().trim());
        } else if (!StringUtils.hasText(entity.getStaffNo())) {
            entity.setStaffNo("YG" + (System.currentTimeMillis() % 1_000_000));
        }

        if (entity.getId() == null) {
            staffMapper.insert(entity);
        } else {
            staffMapper.updateById(entity);
        }

        bindIdCardFiles(entity);
        if (staffOrgService != null && StringUtils.hasText(entity.getDepartment())) {
            staffOrgService.ensureDepartmentAndPosition(entity.getDepartment(), entity.getPosition());
        }
        return entity;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteStaff(Long id) {
        if (id == null) return;
        staffMapper.deleteById(id);
        shiftMapper.delete(new LambdaQueryWrapper<OaStaffShift>().eq(OaStaffShift::getStaffId, id));
    }

    public Map<String, Object> getRoster(LocalDate startDate, LocalDate endDate,
                                         String unitName, String position, String keyword) {
        LocalDate start = startDate != null ? startDate : LocalDate.now().minusDays(LocalDate.now().getDayOfWeek().getValue() - 1L);
        LocalDate end = endDate != null && !endDate.isBefore(start) ? endDate : start.plusDays(6);

        List<OaParkStaff> staffList = listStaff(keyword, unitName, position, null)
                .stream()
                .filter(s -> !"RESIGNED".equalsIgnoreCase(s.getWorkStatus()))
                .toList();

        List<OaStaffShift> shifts = List.of();
        if (!staffList.isEmpty()) {
            List<Long> staffIds = staffList.stream().map(OaParkStaff::getId).toList();
            shifts = shiftMapper.selectList(new LambdaQueryWrapper<OaStaffShift>()
                    .in(OaStaffShift::getStaffId, staffIds)
                    .ge(OaStaffShift::getShiftDate, start)
                    .le(OaStaffShift::getShiftDate, end)
                    .orderByAsc(OaStaffShift::getShiftDate)
                    .orderByAsc(OaStaffShift::getId));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("startDate", start.toString());
        out.put("endDate", end.toString());
        out.put("staffList", staffList);
        out.put("shifts", shifts);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public OaStaffShift saveShift(ShiftSaveReq req) {
        if (req == null || req.staffId() == null || req.shiftDate() == null) {
            throw new BizException("请选择员工与排班日期");
        }
        OaParkStaff staff = staffMapper.selectById(req.staffId());
        if (staff == null) {
            throw new BizException("员工不存在");
        }
        if (!StringUtils.hasText(req.shiftCode()) || "CLEAR".equalsIgnoreCase(req.shiftCode())) {
            shiftMapper.delete(new LambdaQueryWrapper<OaStaffShift>()
                    .eq(OaStaffShift::getStaffId, req.staffId())
                    .eq(OaStaffShift::getShiftDate, req.shiftDate()));
            return null;
        }
        return upsertShift(req.staffId(), req.shiftDate(), req.shiftCode(), req.shiftName(),
                req.startTime(), req.endTime(), req.postArea(), req.remark());
    }

    @Transactional(rollbackFor = Exception.class)
    public int batchAssignShifts(BatchShiftReq req) {
        if (req == null || req.staffIds() == null || req.staffIds().isEmpty()) {
            throw new BizException("请至少选择一名员工");
        }
        if (req.startDate() == null || req.endDate() == null || req.endDate().isBefore(req.startDate())) {
            throw new BizException("请选择有效的排班日期范围");
        }
        if (req.startDate().plusDays(31).isBefore(req.endDate())) {
            throw new BizException("单次批量排班跨度不能超过 31 天");
        }
        if (!StringUtils.hasText(req.shiftCode())) {
            throw new BizException("请选择班次");
        }

        int count = 0;
        for (Long staffId : req.staffIds().stream().filter(Objects::nonNull).distinct().toList()) {
            for (LocalDate d = req.startDate(); !d.isAfter(req.endDate()); d = d.plusDays(1)) {
                if ("CLEAR".equalsIgnoreCase(req.shiftCode())) {
                    count += shiftMapper.delete(new LambdaQueryWrapper<OaStaffShift>()
                            .eq(OaStaffShift::getStaffId, staffId)
                            .eq(OaStaffShift::getShiftDate, d));
                } else {
                    upsertShift(staffId, d, req.shiftCode(), req.shiftName(),
                            req.startTime(), req.endTime(), req.postArea(), req.remark());
                    count++;
                }
            }
        }
        return count;
    }

    @Transactional(rollbackFor = Exception.class)
    public int copyPreviousWeek(CopyWeekReq req) {
        LocalDate targetStart = req != null && req.targetWeekStart() != null
                ? req.targetWeekStart()
                : LocalDate.now().minusDays(LocalDate.now().getDayOfWeek().getValue() - 1L);
        LocalDate prevStart = targetStart.minusDays(7);
        LocalDate prevEnd = targetStart.minusDays(1);
        boolean overwrite = req != null && Boolean.TRUE.equals(req.overwrite());

        List<OaStaffShift> prevShifts = shiftMapper.selectList(new LambdaQueryWrapper<OaStaffShift>()
                .ge(OaStaffShift::getShiftDate, prevStart)
                .le(OaStaffShift::getShiftDate, prevEnd));
        if (prevShifts.isEmpty()) {
            throw new BizException("上周暂无排班记录可复制");
        }

        int copied = 0;
        for (OaStaffShift src : prevShifts) {
            LocalDate targetDate = src.getShiftDate().plusDays(7);
            OaStaffShift existed = shiftMapper.selectOne(new LambdaQueryWrapper<OaStaffShift>()
                    .eq(OaStaffShift::getStaffId, src.getStaffId())
                    .eq(OaStaffShift::getShiftDate, targetDate)
                    .last("LIMIT 1"));
            if (existed != null && !overwrite) continue;
            upsertShift(src.getStaffId(), targetDate, src.getShiftCode(), src.getShiftName(),
                    src.getStartTime(), src.getEndTime(), src.getPostArea(), src.getRemark());
            copied++;
        }
        return copied;
    }

    private OaStaffShift upsertShift(Long staffId, LocalDate shiftDate, String rawCode,
                                     String shiftName, String startTime, String endTime,
                                     String postArea, String remark) {
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        OaStaffShiftConfig customCfg = shiftConfigMapper == null ? null : shiftConfigMapper.selectOne(
                new LambdaQueryWrapper<OaStaffShiftConfig>()
                        .eq(OaStaffShiftConfig::getShiftCode, code)
                        .last("LIMIT 1"));
        ShiftPreset preset = SHIFT_PRESETS.get(code);
        String resolvedName = StringUtils.hasText(shiftName) ? shiftName.trim()
                : (customCfg != null && StringUtils.hasText(customCfg.getShiftName()) ? customCfg.getShiftName().trim()
                : (preset != null ? preset.name() : code));
        String resolvedStart = StringUtils.hasText(startTime) ? startTime.trim()
                : (customCfg != null && StringUtils.hasText(customCfg.getStartTime()) ? customCfg.getStartTime().trim()
                : (preset != null ? preset.startTime() : ""));
        String resolvedEnd = StringUtils.hasText(endTime) ? endTime.trim()
                : (customCfg != null && StringUtils.hasText(customCfg.getEndTime()) ? customCfg.getEndTime().trim()
                : (preset != null ? preset.endTime() : ""));

        OaStaffShift existed = shiftMapper.selectOne(new LambdaQueryWrapper<OaStaffShift>()
                .eq(OaStaffShift::getStaffId, staffId)
                .eq(OaStaffShift::getShiftDate, shiftDate)
                .last("LIMIT 1"));
        if (existed == null) {
            OaStaffShift entity = new OaStaffShift();
            entity.setStaffId(staffId);
            entity.setShiftDate(shiftDate);
            entity.setShiftCode(code);
            entity.setShiftName(resolvedName);
            entity.setStartTime(resolvedStart);
            entity.setEndTime(resolvedEnd);
            entity.setPostArea(nvl(postArea));
            entity.setRemark(nvl(remark));
            shiftMapper.insert(entity);
            return entity;
        }
        existed.setShiftCode(code);
        existed.setShiftName(resolvedName);
        existed.setStartTime(resolvedStart);
        existed.setEndTime(resolvedEnd);
        existed.setPostArea(nvl(postArea));
        existed.setRemark(nvl(remark));
        shiftMapper.updateById(existed);
        return existed;
    }

    private void bindIdCardFiles(OaParkStaff staff) {
        if (sysFileMapper == null || staff.getId() == null) return;
        List<Long> idCardIds = new ArrayList<>();
        if (staff.getIdCardFrontFileId() != null && staff.getIdCardFrontFileId() > 0) {
            idCardIds.add(staff.getIdCardFrontFileId());
        }
        if (staff.getIdCardBackFileId() != null && staff.getIdCardBackFileId() > 0) {
            idCardIds.add(staff.getIdCardBackFileId());
        }
        if (!idCardIds.isEmpty()) {
            sysFileMapper.update(null, new UpdateWrapper<SysFile>()
                    .in("id", idCardIds)
                    .eq("biz_type", "oa_staff_idcard")
                    .isNull("biz_id")
                    .set("biz_id", staff.getId()));
        }
        if (staff.getNoCrimeFileId() != null && staff.getNoCrimeFileId() > 0) {
            sysFileMapper.update(null, new UpdateWrapper<SysFile>()
                    .eq("id", staff.getNoCrimeFileId())
                    .eq("biz_type", "oa_staff_no_crime")
                    .isNull("biz_id")
                    .set("biz_id", staff.getId()));
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nvl(String s) {
        return s == null ? "" : s.trim();
    }
}
