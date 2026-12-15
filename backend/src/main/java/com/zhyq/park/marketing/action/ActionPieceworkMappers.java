package com.zhyq.park.marketing.action;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** V3.1 零底薪 S1~S6 过程动作计件 Mapper 集合。 */
public final class ActionPieceworkMappers {

    private ActionPieceworkMappers() {}

    @Mapper
    public interface ActionPieceRuleMapper extends BaseMapper<ActionPieceworkEntities.ActionPieceRule> {}

    @Mapper
    public interface ActionRecordMapper extends BaseMapper<ActionPieceworkEntities.ActionRecord> {}

    @Mapper
    public interface ActionDedup90dMapper extends BaseMapper<ActionPieceworkEntities.ActionDedup90d> {}

    @Mapper
    public interface ActionSpotCheckMapper extends BaseMapper<ActionPieceworkEntities.ActionSpotCheck> {}

    @Mapper
    public interface ActionMonthlyLedgerMapper extends BaseMapper<ActionPieceworkEntities.ActionMonthlyLedger> {}
}
