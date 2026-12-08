package com.pcb.leadintelligence.crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.crm.domain.CompanySource;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 外部来源 Mapper：只写 SQL。
 */
@Mapper
public interface CompanySourceMapper extends BaseMapper<CompanySource> {

    /** 某公司（owner 限定）的来源记录，按采集时间降序。 */
    @Select("SELECT * FROM company_sources" +
            " WHERE owner_id = #{ownerId} AND company_id = #{companyId}" +
            " ORDER BY collected_at DESC, id DESC")
    List<CompanySource> findByCompany(@Param("ownerId") Long ownerId,
                                      @Param("companyId") Long companyId);
}
