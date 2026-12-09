package com.pcb.leadintelligence.settings.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.pcb.leadintelligence.settings.domain.OwnerSetting;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * Owner 设置 Mapper：只写 SQL。
 *
 * <p>{@code general}/{@code followup}/{@code ai} 以 JSONB 存储，读时由 JacksonTypeHandler
 * 反序列化。写入用 {@code CAST(... AS JSONB)}，与 {@code AuditEventMapper} 同一约定。
 */
@Mapper
public interface OwnerSettingMapper extends BaseMapper<OwnerSetting> {

    @Select("SELECT id, owner_id, version, general, followup, ai, updated_at, updated_by" +
            " FROM owner_settings WHERE owner_id = #{ownerId}")
    @Results({
            @Result(column = "id", property = "id"),
            @Result(column = "owner_id", property = "ownerId"),
            @Result(column = "version", property = "version"),
            @Result(column = "general", property = "general",
                    typeHandler = JacksonTypeHandler.class),
            @Result(column = "followup", property = "followup",
                    typeHandler = JacksonTypeHandler.class),
            @Result(column = "ai", property = "ai", typeHandler = JacksonTypeHandler.class),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "updated_by", property = "updatedBy")
    })
    OwnerSetting findByOwner(@Param("ownerId") Long ownerId);

    /** 首次读取时按默认设置建行（单 owner 单行，uk_owner_settings_owner 保证幂等）。 */
    @Insert("INSERT INTO owner_settings (id, owner_id, version, general, followup, ai, updated_at, updated_by)" +
            " VALUES (#{id}, #{ownerId}, 1," +
            "         CAST(#{general} AS JSONB), CAST(#{followup} AS JSONB), CAST(#{ai} AS JSONB)," +
            "         now(), #{updatedBy})" +
            " ON CONFLICT (owner_id) DO NOTHING")
    @Options(useGeneratedKeys = false)
    int insertDefaults(@Param("id") Long id,
                       @Param("ownerId") Long ownerId,
                       @Param("general") String general,
                       @Param("followup") String followup,
                       @Param("ai") String ai,
                       @Param("updatedBy") Long updatedBy);

    /**
     * 乐观锁保存：{@code version} 不匹配时影响 0 行，调用方转 409 STALE_VERSION。
     * 三节 JSON 整体替换（服务层先读旧值再合并），updated_at/updated_by 由本语句写。
     */
    @Update("UPDATE owner_settings SET version = version + 1," +
            "         general = CAST(#{general} AS JSONB)," +
            "         followup = CAST(#{followup} AS JSONB)," +
            "         ai = CAST(#{ai} AS JSONB)," +
            "         updated_at = now(), updated_by = #{updatedBy}" +
            " WHERE owner_id = #{ownerId} AND version = #{expectedVersion}")
    int saveAtVersion(@Param("ownerId") Long ownerId,
                      @Param("expectedVersion") long expectedVersion,
                      @Param("general") String general,
                      @Param("followup") String followup,
                      @Param("ai") String ai,
                      @Param("updatedBy") Long updatedBy);

    /**
     * AI 连接测试结果写入（{@code ai.lastTest}，纯显示元数据，不参与乐观锁——
     * 测试不改动设置语义，version 不变）。
     */
    @Update("UPDATE owner_settings SET ai = CAST(#{ai} AS JSONB), updated_at = now()" +
            " WHERE owner_id = #{ownerId}")
    int updateAi(@Param("ownerId") Long ownerId, @Param("ai") String ai);
}
