package com.zhyq.park.crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhyq.park.crm.entity.InvCustomer;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface InvCustomerMapper extends BaseMapper<InvCustomer> {

    @Select("SELECT COALESCE(MAX(CAST(SUBSTRING(customer_no, LENGTH(#{prefix}) + 1) AS UNSIGNED)), 0) " +
            "FROM crm_inv_customer WHERE customer_no LIKE CONCAT(#{prefix}, '%')")
    int maxNoSeq(@Param("prefix") String prefix);
}
