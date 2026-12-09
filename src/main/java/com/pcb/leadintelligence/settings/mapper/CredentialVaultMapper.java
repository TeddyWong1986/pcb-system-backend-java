package com.pcb.leadintelligence.settings.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.settings.domain.CredentialEntry;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 凭据库 Mapper：只写 SQL。密文只在这张表里流转，任何设置/导出 SQL 都不会 SELECT 它。
 */
@Mapper
public interface CredentialVaultMapper extends BaseMapper<CredentialEntry> {

    @Select("SELECT * FROM credential_vault" +
            " WHERE owner_id = #{ownerId} AND scope = #{scope} AND reference_key = #{referenceKey}")
    CredentialEntry find(@Param("ownerId") Long ownerId,
                         @Param("scope") String scope,
                         @Param("referenceKey") String referenceKey);

    /**
     * 保存或轮换：{@code (owner_id, scope, reference_key)} 唯一，冲突时整体替换密文与
     * key_version（轮换语义），并刷新 rotated_at。
     */
    @Insert("INSERT INTO credential_vault (id, owner_id, scope, reference_key, ciphertext, key_version," +
            "                                  masked_hint, created_at, rotated_at)" +
            " VALUES (#{entry.id}, #{entry.ownerId}, #{entry.scope}, #{entry.referenceKey}," +
            "         #{entry.ciphertext}, #{entry.keyVersion}, #{entry.maskedHint}, now(), now())" +
            " ON CONFLICT (owner_id, scope, reference_key) DO UPDATE SET" +
            "     ciphertext = EXCLUDED.ciphertext," +
            "     key_version = EXCLUDED.key_version," +
            "     masked_hint = EXCLUDED.masked_hint," +
            "     rotated_at = now()")
    int saveOrUpdate(@Param("entry") CredentialEntry entry);

    /** 轮换监审计用：该 Owner 最近轮换记录（不取密文）。 */
    @Select("SELECT COUNT(*) FROM credential_vault WHERE owner_id = #{ownerId} AND rotated_at IS NOT NULL")
    long rotatedCount(@Param("ownerId") Long ownerId);
}
