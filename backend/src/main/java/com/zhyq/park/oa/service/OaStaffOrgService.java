package com.zhyq.park.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffDepartment;
import com.zhyq.park.oa.entity.OaStaffPerfTemplate;
import com.zhyq.park.oa.entity.OaStaffPosition;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import com.zhyq.park.oa.mapper.OaStaffDepartmentMapper;
import com.zhyq.park.oa.mapper.OaStaffPerfTemplateMapper;
import com.zhyq.park.oa.mapper.OaStaffPositionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * 员工部门与岗位配置服务：
 * - 自动保留并同步现有 oa_park_staff 已手工填写的部门与岗位，确保零数据丢失；
 * - 支持新增/重命名/删除部门与岗位，重命名时联动同步关联员工与绩效模板引用。
 */
@Service
@RequiredArgsConstructor
public class OaStaffOrgService {

    private static final List<String> BUILTIN_DEPARTMENTS = List.of(
            "物业管理部", "安保部", "工程部", "环境部"
    );

    private final OaStaffDepartmentMapper deptMapper;
    private final OaStaffPositionMapper posMapper;
    private final OaParkStaffMapper staffMapper;
    private final OaStaffPerfTemplateMapper templateMapper;

    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> listOrgTree() {
        syncFromExistingStaff();

        List<OaStaffDepartment> depts = deptMapper.selectList(
                new LambdaQueryWrapper<OaStaffDepartment>()
                        .orderByAsc(OaStaffDepartment::getSort)
                        .orderByAsc(OaStaffDepartment::getId));
        List<OaStaffPosition> positions = posMapper.selectList(
                new LambdaQueryWrapper<OaStaffPosition>()
                        .orderByAsc(OaStaffPosition::getSort)
                        .orderByAsc(OaStaffPosition::getId));
        List<OaParkStaff> allStaff = staffMapper.selectList(
                new LambdaQueryWrapper<OaParkStaff>()
                        .select(OaParkStaff::getId, OaParkStaff::getDepartment, OaParkStaff::getPosition, OaParkStaff::getWorkStatus));

        Map<String, Integer> deptStaffCount = new HashMap<>();
        Map<String, Integer> posStaffCount = new HashMap<>();
        for (OaParkStaff s : allStaff) {
            String d = nvl(s.getDepartment());
            String p = nvl(s.getPosition());
            if (!d.isEmpty()) {
                deptStaffCount.merge(d, 1, Integer::sum);
                if (!p.isEmpty()) {
                    posStaffCount.merge(d + "::" + p, 1, Integer::sum);
                }
            }
        }

        Map<Long, List<Map<String, Object>>> posByDeptId = new LinkedHashMap<>();
        for (OaStaffPosition p : positions) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("id", p.getId());
            pm.put("departmentId", p.getDepartmentId());
            pm.put("departmentName", nvl(p.getDepartmentName()));
            pm.put("name", nvl(p.getName()));
            pm.put("sort", p.getSort() == null ? 100 : p.getSort());
            pm.put("remark", nvl(p.getRemark()));
            pm.put("staffCount", posStaffCount.getOrDefault(nvl(p.getDepartmentName()) + "::" + nvl(p.getName()), 0));
            posByDeptId.computeIfAbsent(p.getDepartmentId(), k -> new ArrayList<>()).add(pm);
        }

        List<Map<String, Object>> tree = new ArrayList<>();
        for (OaStaffDepartment d : depts) {
            Map<String, Object> dm = new LinkedHashMap<>();
            dm.put("id", d.getId());
            dm.put("name", nvl(d.getName()));
            dm.put("sort", d.getSort() == null ? 100 : d.getSort());
            dm.put("remark", nvl(d.getRemark()));
            dm.put("staffCount", deptStaffCount.getOrDefault(nvl(d.getName()), 0));
            dm.put("positions", posByDeptId.getOrDefault(d.getId(), List.of()));
            tree.add(dm);
        }
        return tree;
    }

    /**
     * 确保某个部门和岗位在配置表中存在（供新增/编辑员工时静默同步调用，不抛异常影响员工保存）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void ensureDepartmentAndPosition(String departmentName, String positionName) {
        String dept = nvl(departmentName);
        String pos = nvl(positionName);
        if (dept.isEmpty()) return;

        OaStaffDepartment d = deptMapper.selectOne(new LambdaQueryWrapper<OaStaffDepartment>()
                .eq(OaStaffDepartment::getName, dept)
                .last("LIMIT 1"));
        if (d == null) {
            d = new OaStaffDepartment();
            d.setName(dept);
            d.setSort(100);
            d.setRemark("");
            deptMapper.insert(d);
        }
        if (!pos.isEmpty()) {
            OaStaffPosition p = posMapper.selectOne(new LambdaQueryWrapper<OaStaffPosition>()
                    .eq(OaStaffPosition::getDepartmentId, d.getId())
                    .eq(OaStaffPosition::getName, pos)
                    .last("LIMIT 1"));
            if (p == null) {
                p = new OaStaffPosition();
                p.setDepartmentId(d.getId());
                p.setDepartmentName(d.getName());
                p.setName(pos);
                p.setSort(100);
                p.setRemark("");
                posMapper.insert(p);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public OaStaffDepartment saveDepartment(OaStaffDepartment req) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException("请填写部门名称");
        }
        String name = req.getName().trim();
        OaStaffDepartment dup = deptMapper.selectOne(new LambdaQueryWrapper<OaStaffDepartment>()
                .eq(OaStaffDepartment::getName, name)
                .ne(req.getId() != null, OaStaffDepartment::getId, req.getId())
                .last("LIMIT 1"));
        if (dup != null) {
            throw new BizException("部门「" + name + "」已存在");
        }

        if (req.getId() == null) {
            OaStaffDepartment entity = new OaStaffDepartment();
            entity.setName(name);
            entity.setSort(req.getSort() != null ? req.getSort() : 100);
            entity.setRemark(nvl(req.getRemark()));
            deptMapper.insert(entity);
            return entity;
        }

        OaStaffDepartment existing = deptMapper.selectById(req.getId());
        if (existing == null) {
            throw new BizException("部门不存在");
        }
        String oldName = nvl(existing.getName());
        existing.setName(name);
        if (req.getSort() != null) existing.setSort(req.getSort());
        existing.setRemark(nvl(req.getRemark()));
        deptMapper.updateById(existing);

        // 若部门更名，同步更新岗位快照、员工档案部门名及绩效模板适用部门，保持关联不断裂
        if (!oldName.isEmpty() && !oldName.equals(name)) {
            posMapper.update(null, new LambdaUpdateWrapper<OaStaffPosition>()
                    .eq(OaStaffPosition::getDepartmentId, existing.getId())
                    .set(OaStaffPosition::getDepartmentName, name));
            staffMapper.update(null, new LambdaUpdateWrapper<OaParkStaff>()
                    .eq(OaParkStaff::getDepartment, oldName)
                    .set(OaParkStaff::getDepartment, name));
            templateMapper.update(null, new LambdaUpdateWrapper<OaStaffPerfTemplate>()
                    .eq(OaStaffPerfTemplate::getDepartmentScope, oldName)
                    .set(OaStaffPerfTemplate::getDepartmentScope, name));
        }
        return existing;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteDepartment(Long id) {
        if (id == null) return;
        OaStaffDepartment dept = deptMapper.selectById(id);
        if (dept == null) return;
        long staffCnt = staffMapper.selectCount(new LambdaQueryWrapper<OaParkStaff>()
                .eq(OaParkStaff::getDepartment, dept.getName()));
        if (staffCnt > 0) {
            throw new BizException("部门「" + dept.getName() + "」下仍有 " + staffCnt + " 名员工，请先调整员工所属部门后再删除");
        }
        posMapper.delete(new LambdaQueryWrapper<OaStaffPosition>().eq(OaStaffPosition::getDepartmentId, id));
        deptMapper.deleteById(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public OaStaffPosition savePosition(OaStaffPosition req) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException("请填写岗位名称");
        }
        if (req.getDepartmentId() == null) {
            throw new BizException("请选择所属部门");
        }
        OaStaffDepartment dept = deptMapper.selectById(req.getDepartmentId());
        if (dept == null) {
            throw new BizException("所属部门不存在");
        }
        String name = req.getName().trim();
        OaStaffPosition dup = posMapper.selectOne(new LambdaQueryWrapper<OaStaffPosition>()
                .eq(OaStaffPosition::getDepartmentId, dept.getId())
                .eq(OaStaffPosition::getName, name)
                .ne(req.getId() != null, OaStaffPosition::getId, req.getId())
                .last("LIMIT 1"));
        if (dup != null) {
            throw new BizException("部门「" + dept.getName() + "」下已存在岗位「" + name + "」");
        }

        if (req.getId() == null) {
            OaStaffPosition entity = new OaStaffPosition();
            entity.setDepartmentId(dept.getId());
            entity.setDepartmentName(dept.getName());
            entity.setName(name);
            entity.setSort(req.getSort() != null ? req.getSort() : 100);
            entity.setRemark(nvl(req.getRemark()));
            posMapper.insert(entity);
            return entity;
        }

        OaStaffPosition existing = posMapper.selectById(req.getId());
        if (existing == null) {
            throw new BizException("岗位不存在");
        }
        String oldName = nvl(existing.getName());
        String oldDeptName = nvl(existing.getDepartmentName());
        existing.setDepartmentId(dept.getId());
        existing.setDepartmentName(dept.getName());
        existing.setName(name);
        if (req.getSort() != null) existing.setSort(req.getSort());
        existing.setRemark(nvl(req.getRemark()));
        posMapper.updateById(existing);

        // 若同部门内岗位更名，同步更新该部门下员工与绩效模板的岗位引用
        if (!oldName.isEmpty() && !oldName.equals(name) && oldDeptName.equals(dept.getName())) {
            staffMapper.update(null, new LambdaUpdateWrapper<OaParkStaff>()
                    .eq(OaParkStaff::getDepartment, dept.getName())
                    .eq(OaParkStaff::getPosition, oldName)
                    .set(OaParkStaff::getPosition, name));
            templateMapper.update(null, new LambdaUpdateWrapper<OaStaffPerfTemplate>()
                    .eq(OaStaffPerfTemplate::getDepartmentScope, dept.getName())
                    .eq(OaStaffPerfTemplate::getPositionScope, oldName)
                    .set(OaStaffPerfTemplate::getPositionScope, name));
        }
        return existing;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deletePosition(Long id) {
        if (id == null) return;
        OaStaffPosition pos = posMapper.selectById(id);
        if (pos == null) return;
        long staffCnt = staffMapper.selectCount(new LambdaQueryWrapper<OaParkStaff>()
                .eq(OaParkStaff::getDepartment, nvl(pos.getDepartmentName()))
                .eq(OaParkStaff::getPosition, nvl(pos.getName())));
        if (staffCnt > 0) {
            throw new BizException("岗位「" + pos.getName() + "」下仍有 " + staffCnt + " 名员工，请先调整员工岗位后再删除");
        }
        posMapper.deleteById(id);
    }

    /**
     * 幂等确保 4 个默认部门 + 现有 oa_park_staff 中手工填写的所有部门和岗位都在配置表中可见。
     */
    private void syncFromExistingStaff() {
        List<OaStaffDepartment> existingDepts = deptMapper.selectList(new LambdaQueryWrapper<>());
        Map<String, OaStaffDepartment> deptByName = new HashMap<>();
        for (OaStaffDepartment d : existingDepts) {
            deptByName.put(nvl(d.getName()), d);
        }

        int sort = 10;
        for (String builtin : BUILTIN_DEPARTMENTS) {
            if (!deptByName.containsKey(builtin)) {
                OaStaffDepartment d = new OaStaffDepartment();
                d.setName(builtin);
                d.setSort(sort);
                d.setRemark("");
                deptMapper.insert(d);
                deptByName.put(builtin, d);
            }
            sort += 10;
        }

        List<OaStaffPosition> existingPositions = posMapper.selectList(new LambdaQueryWrapper<>());
        Set<String> posKeys = new HashSet<>();
        for (OaStaffPosition p : existingPositions) {
            posKeys.add(p.getDepartmentId() + "::" + nvl(p.getName()));
        }

        List<OaParkStaff> allStaff = staffMapper.selectList(
                new LambdaQueryWrapper<OaParkStaff>()
                        .select(OaParkStaff::getDepartment, OaParkStaff::getPosition));
        for (OaParkStaff s : allStaff) {
            String dName = nvl(s.getDepartment());
            String pName = nvl(s.getPosition());
            if (dName.isEmpty()) continue;

            OaStaffDepartment d = deptByName.get(dName);
            if (d == null) {
                d = new OaStaffDepartment();
                d.setName(dName);
                d.setSort(100);
                d.setRemark("从员工档案同步");
                deptMapper.insert(d);
                deptByName.put(dName, d);
            }
            if (!pName.isEmpty()) {
                String key = d.getId() + "::" + pName;
                if (posKeys.add(key)) {
                    OaStaffPosition p = new OaStaffPosition();
                    p.setDepartmentId(d.getId());
                    p.setDepartmentName(d.getName());
                    p.setName(pName);
                    p.setSort(100);
                    p.setRemark("从员工档案同步");
                    posMapper.insert(p);
                }
            }
        }
    }

    private static String nvl(String s) {
        return s == null ? "" : s.trim();
    }
}
