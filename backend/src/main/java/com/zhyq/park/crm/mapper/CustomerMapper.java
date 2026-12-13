package com.zhyq.park.crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhyq.park.crm.entity.Customer;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

public interface CustomerMapper extends BaseMapper<Customer> {
    @Select("""
            SELECT id FROM crm_customer WHERE tenant_id = #{tenantId} AND active_credit_code = #{code}
            UNION
            SELECT c.id FROM crm_public_sea_meta m JOIN crm_customer c
                ON c.id = m.customer_id AND c.tenant_id = m.tenant_id AND c.deleted = 0
            WHERE m.tenant_id = #{tenantId} AND m.credit_code = #{code}
            LIMIT 2
            """)
    java.util.List<Long> findActiveByCreditCode(@Param("tenantId") Long tenantId, @Param("code") String code);
    /** 分派、归属与合同激活共享此行锁，避免并发改变同一客户的承接方。 */
    @Select("SELECT * FROM crm_customer WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Customer selectForUpdate(@Param("id") Long id);

    @Select("""
        SELECT COALESCE(MAX(COALESCE(a.status,'pending')),'no_demand')
        FROM crm_customer c JOIN crm_quote_intake q
          ON q.customer_id=c.id AND q.tenant_id=c.tenant_id AND q.project_id=c.project_id
        LEFT JOIN crm_quote_advice a ON a.customer_id=q.customer_id AND a.tenant_id=q.tenant_id AND a.project_id=q.project_id
         WHERE c.id=#{id} AND c.deleted=0 AND q.submitted_at IS NOT NULL
        """)
    String initialQuoteState(@Param("id") Long id);

    /**
     * 原始报备锁不填 confirmed_at，转移及签约补锁有确认时间，不扣接收人的日限。
     * 释放或删除不能退回额度。仅当日无对应锁记录时，才用客户建档日兜底。
     */
    @Select("""
            SELECT COUNT(*) FROM (
                SELECT customer_id FROM (
                    SELECT id AS customer_id, NULL AS reported FROM crm_customer
                    WHERE referrer_id = #{promoterId} AND create_time >= #{since}
                    UNION ALL
                    SELECT customer_id, CASE WHEN confirmed_at IS NULL THEN 1 ELSE 0 END
                    FROM crm_customer_lock
                    WHERE promoter_id = #{promoterId} AND create_time >= #{since}
                ) records_by_customer
                GROUP BY customer_id
                HAVING COALESCE(MAX(reported), 1) = 1
            ) daily_referrals
            """)
    long countReferralsSince(@Param("promoterId") Long promoterId, @Param("since") LocalDateTime since);
}
