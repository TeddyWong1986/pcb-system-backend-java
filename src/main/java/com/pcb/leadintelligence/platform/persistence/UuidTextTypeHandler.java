package com.pcb.leadintelligence.platform.persistence;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/**
 * PostgreSQL {@code uuid} 列按「UUID 文本」读写（实体侧保持 {@code String}）。
 *
 * <p>为什么需要它：MyBatis 对 {@code String} 参数默认按 {@code varchar} 绑定，PostgreSQL 对
 * {@code uuid} 列拒绝 {@code character varying} 表达式（{@code column "event_id" is of type uuid
 * but expression is of type character varying}）。这里把参数按 {@link Types#OTHER} 送出，
 * 驱动以未知类型发送，PG 在 INSERT/比较语境里按目标列类型解析为 uuid——与
 * {@link JsonbTextTypeHandler} 处理 JSONB 的手法一致。
 *
 * <p>读侧 uuid 列的 {@code getString} 返回规范文本，直接可用。
 */
@MappedTypes(String.class)
@MappedJdbcTypes(value = JdbcType.OTHER, includeNullJdbcType = true)
public class UuidTextTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setObject(i, parameter, Types.OTHER);
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getString(columnName);
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getString(columnIndex);
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getString(columnIndex);
    }
}
