package com.zhyq.park.marketing.v3.persistence;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * V138 ~ V141 全部 16 张扩展表 MyBatis-Plus Mapper 接口集。
 */
public final class V3Mappers {

    private V3Mappers() {}

    @Mapper
    public interface WarehouseDispatchExtMapper extends BaseMapper<V3Entities.WarehouseDispatchExt> {}

    @Mapper
    public interface WarehouseMonthlyScoreMapper extends BaseMapper<V3Entities.WarehouseMonthlyScore> {}

    @Mapper
    public interface WarehouseScoreInputMapper extends BaseMapper<V3Entities.WarehouseScoreInput> {}

    @Mapper
    public interface WhInquiryShowingMapper extends BaseMapper<V3Entities.WhInquiryShowing> {}

    @Mapper
    public interface ContractV3ExtMapper extends BaseMapper<V3Entities.ContractV3Ext> {}

    @Mapper
    public interface ContractSubWarehouseMapper extends BaseMapper<V3Entities.ContractSubWarehouse> {}

    @Mapper
    public interface WarehouseClaimMapper extends BaseMapper<V3Entities.WarehouseClaim> {}

    @Mapper
    public interface SettlementDisputeMapper extends BaseMapper<V3Entities.SettlementDispute> {}

    @Mapper
    public interface CommissionV3LedgerMapper extends BaseMapper<V3Entities.CommissionV3Ledger> {}

    @Mapper
    public interface PromoterTrackExtMapper extends BaseMapper<V3Entities.PromoterTrackExt> {}

    @Mapper
    public interface DirectGradeRuleMapper extends BaseMapper<V3Entities.DirectGradeRule> {}

    @Mapper
    public interface VisitCheckinMapper extends BaseMapper<V3Entities.VisitCheckin> {}

    @Mapper
    public interface DirectMonthlyKpiMapper extends BaseMapper<V3Entities.DirectMonthlyKpi> {}

    @Mapper
    public interface DirectPayrollBillMapper extends BaseMapper<V3Entities.DirectPayrollBill> {}

    @Mapper
    public interface ContractCommissionPlanMapper extends BaseMapper<V3Entities.ContractCommissionPlan> {}

    @Mapper
    public interface DirectKpiAppealReviewMapper extends BaseMapper<V3Entities.DirectKpiAppealReview> {}

    @Mapper
    public interface InternalDeviceMutexGuardMapper extends BaseMapper<V3Entities.InternalDeviceMutexGuard> {}

    @Mapper
    public interface ZhirenOutboxMapper extends BaseMapper<V3Entities.ZhirenOutbox> {}

    @Mapper
    public interface PayeeEntityMapper extends BaseMapper<V3Entities.PayeeEntity> {}

    @Mapper
    public interface ExternalInvoiceMapper extends BaseMapper<V3Entities.ExternalInvoice> {}

    @Mapper
    public interface ExternalPayoutMapper extends BaseMapper<V3Entities.ExternalPayout> {}

    @Mapper
    public interface WarehouseInvoiceMapper extends BaseMapper<V3Entities.WarehouseInvoice> {}

    @Mapper
    public interface WarehousePaymentMapper extends BaseMapper<V3Entities.WarehousePayment> {}
}
