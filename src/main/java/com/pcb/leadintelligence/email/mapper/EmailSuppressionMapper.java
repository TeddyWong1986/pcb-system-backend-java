package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailSuppression;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 抑制表 Mapper（email_suppressions，迁移 V11）。
 *
 * <p>J13 预检只读；写入由 J14 交付。
 */
@Mapper
public interface EmailSuppressionMapper extends BaseMapper<EmailSuppression> {

    /** 收件人在抑制表中（任一理由即命中）。 */
    @Select("""
            SELECT COUNT(*) FROM email_suppressions
             WHERE owner_id = #{ownerId} AND email = #{email}
            """)
    long countForEmail(@Param("ownerId") long ownerId, @Param("email") String email);

    @Select("""
            SELECT reason FROM email_suppressions
             WHERE owner_id = #{ownerId} AND email = #{email}
            """)
    List<String> findReasons(@Param("ownerId") long ownerId, @Param("email") String email);
}
