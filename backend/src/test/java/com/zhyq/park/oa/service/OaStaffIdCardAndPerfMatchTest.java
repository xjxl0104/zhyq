package com.zhyq.park.oa.service;

import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.entity.OaStaffPerfTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OaStaffIdCardAndPerfMatchTest {

    @Test
    void extractsAndValidatesChineseIdCardFromOcrText() {
        // 合法 18 位测试号（校验位 X）
        String validId = "11010519491231002X";
        assertTrue(OaStaffIdCardOcrService.isValidChineseIdCard(validId));
        assertFalse(OaStaffIdCardOcrService.isValidChineseIdCard("110105194912310029"));

        assertEquals(validId, OaStaffIdCardOcrService.extractChineseIdCard("公民身份号码 110105 19491231 002x"));
        // OCR 形近字容错（O -> 0, l -> 1）
        assertEquals(validId, OaStaffIdCardOcrService.extractChineseIdCard("公民身份号码 llO1O51949l23lOO2X"));
    }

    @Test
    void matchesTemplateByDepartmentAndPositionPriority() {
        OaStaffPerfTemplate def = tpl(1L, "通用默认模板", "", "", 1);
        OaStaffPerfTemplate secDept = tpl(2L, "保安月度绩效模板", "安保部", "", 0);
        OaStaffPerfTemplate secLead = tpl(3L, "保安队长专项绩效模板", "安保部", "保安队长", 0);
        OaStaffPerfTemplate cleanDept = tpl(4L, "保洁月度绩效模板", "环境部", "", 0);
        OaStaffPerfTemplate engDept = tpl(5L, "工程月度绩效模板", "工程部", "", 0);
        List<OaStaffPerfTemplate> templates = List.of(def, secDept, secLead, cleanDept, engDept);

        // 1) 部门+岗位精确匹配优先于纯部门匹配
        assertEquals(3L, OaStaffPerformanceService.matchTemplateForStaff(staff("安保部", "保安队长"), templates).getId());
        // 2) 同部门其他岗位命中部门级模板（适用岗位为空）
        assertEquals(2L, OaStaffPerformanceService.matchTemplateForStaff(staff("安保部", "保安员"), templates).getId());
        // 3) 环境部命中保洁模板
        assertEquals(4L, OaStaffPerformanceService.matchTemplateForStaff(staff("环境部", "保洁员"), templates).getId());
        // 4) 工程部命中工程模板
        assertEquals(5L, OaStaffPerformanceService.matchTemplateForStaff(staff("工程部", "电工技师"), templates).getId());
        // 5) 未配置专属模板的部门回落默认模板
        assertEquals(1L, OaStaffPerformanceService.matchTemplateForStaff(staff("物业管理部", "物业经理"), templates).getId());
    }

    private static OaStaffPerfTemplate tpl(Long id, String name, String dept, String pos, int isDef) {
        OaStaffPerfTemplate t = new OaStaffPerfTemplate();
        t.setId(id);
        t.setName(name);
        t.setDepartmentScope(dept);
        t.setPositionScope(pos);
        t.setIsDefault(isDef);
        t.setStatus(1);
        return t;
    }

    private static OaParkStaff staff(String dept, String pos) {
        OaParkStaff s = new OaParkStaff();
        s.setDepartment(dept);
        s.setPosition(pos);
        return s;
    }
}
