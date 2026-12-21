package com.zhyq.park.marketing.v3;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.action.ActionPieceworkController;
import com.zhyq.park.marketing.action.MpActionPieceworkController;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Set;

/**
 * 首批只开放 V3.1 的查询。按控制器匹配，覆盖旧客户端及人员回调的全部路径别名。
 * 后续按真实业务验收结果逐项放行，不涉及原有报备、平台签约和财务核对。
 */
@Configuration(proxyBeanMethods = false)
@Profile("(!dev & !test) | prod | production")
public class V31ReadOnlyConfig implements WebMvcConfigurer, HandlerInterceptor {
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.showing-enabled:false}")
    private boolean showingEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.expansion-enabled:false}")
    private boolean expansionEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.finance-cutover-enabled:false}")
    private boolean financeCutoverEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.warehouse-score-eval-enabled:false}")
    private boolean warehouseScoreEvalEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.self-warehouse-guard-enabled:false}")
    private boolean selfWarehouseGuardEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.external-payout-enabled:false}")
    private boolean externalPayoutEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.warehouse-payment-enabled:false}")
    private boolean warehousePaymentEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.action-guard-enabled:false}")
    private boolean actionGuardEnabled;
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.poach-penalty-enabled:false}")
    private boolean poachPenaltyEnabled;
    private static final Set<Class<?>> PILOT = Set.of(
            MktV3Controller.class, ActionPieceworkController.class, MpActionPieceworkController.class);

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod endpoint)
                || !PILOT.contains(endpoint.getMethod().getDeclaringClass())) return true;
        if ("OPTIONS".equals(request.getMethod())) return true;
        if (financeCutoverEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && Set.of("reviewV3Refund", "backToBackClaim", "releaseCustomerPaid",
                        "saveCommissionPlan", "bindMasterContract", "reclaimTrustToPark")
                .contains(endpoint.getMethod().getName())) return true;
        if (showingEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && Set.of("createMaskedInquiry", "scanShowingCode", "submitMaskedInquiryQuote")
                .contains(endpoint.getMethod().getName())) return true;
        if (expansionEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && Set.of("addSubWarehouse", "decideWarehouseExpansion", "initializePrimaryAccrualSnapshot",
                        "saveCommissionPlan", "bindMasterContract", "reclaimTrustToPark")
                .contains(endpoint.getMethod().getName())) return true;
        if (warehouseScoreEvalEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && Set.of("saveWarehouseScoreInput", "evaluateWarehouseScores", "evaluateWarehouseScore",
                        "activateWarehouseFourGates")
                .contains(endpoint.getMethod().getName())) return true;
        if (selfWarehouseGuardEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && "markSelfWarehouse".equals(endpoint.getMethod().getName())) return true;
        if (externalPayoutEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && Set.of("registerPayeeEntity", "registerExternalInvoice", "voidExternalInvoice",
                        "prepareExternalPayout", "confirmExternalPayoutPaid").contains(endpoint.getMethod().getName())) return true;
        if (warehousePaymentEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && Set.of("registerWarehouseInvoice", "voidWarehouseInvoice", "prepareWarehousePayment",
                        "confirmWarehousePaymentPaid").contains(endpoint.getMethod().getName())) return true;
        if (poachPenaltyEnabled && endpoint.getMethod().getDeclaringClass() == MktV3Controller.class
                && "executePoachPenalty".equals(endpoint.getMethod().getName())) return true;
        if (actionGuardEnabled && endpoint.getMethod().getDeclaringClass() == MpActionPieceworkController.class
                && Set.of("submit", "uploadEvidence", "customerLocation", "audit", "pendingAudit").contains(endpoint.getMethod().getName())) return true;
        // 动作计件硬校验开启后，督导页的动作记录、抽查、台账与审核、抽查、锁单一并放行；
        // 关闭时这些全员记录、抽检和工资明细不开放。
        if (endpoint.getMethod().getDeclaringClass() == ActionPieceworkController.class
                && ("myProgress".equals(endpoint.getMethod().getName()) || actionGuardEnabled)) return true;
        if ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())) {
            if (endpoint.getMethod().getDeclaringClass() != ActionPieceworkController.class) return true;
        }
        throw new BizException(403, "该功能尚在验收，当前仅开放查询，请刷新后重试");
    }
}
