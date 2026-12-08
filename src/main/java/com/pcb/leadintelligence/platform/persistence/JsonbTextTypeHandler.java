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
 * 把 PostgreSQL {@code JSONB} 列按「原始 JSON 文本」读写，而不是按字段类型反序列化。
 *
 * <p>为什么需要它：{@code idempotency_records.response_body} 存的是任意响应体的 JSON 文本，
 * 读取方再按目标 DTO 反序列化。默认的 {@code JacksonTypeHandler} 会按字段的 Java 类型
 * （{@code String}）去反序列化 JSONB——标量能靠 Jackson 的标量→字符串强制转换蒙混过关，
 * 一旦存的是 JSON 对象（例如批量导入的 {@code ContactImportResult}）就抛
 * {@code MismatchedInputException: Cannot deserialize value of type java.lang.String from Object value}，
 * 让重放路径直接 500。这里保留原文，把「这份 JSON 是什么类型」的决定权交回调用方。
 *
 * <p>实现只用标准 JDBC API：JSONB 列按 {@link Types#OTHER} 写入、按 {@link ResultSet#getString}
 * 读回——驱动对 {@code jsonb} 的 {@code getString} 返回的就是 JSON 文本。这样不需要在编译期
 * 依赖 PostgreSQL 驱动的实现类（驱动是 runtime 作用域）。
 */
@MappedTypes(String.class)
@MappedJdbcTypes(value = JdbcType.OTHER, includeNullJdbcType = true)
public class JsonbTextTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
            throws SQLException {
        // Types.OTHER 让驱动把参数当 jsonb 处理；驱动在未显式指定类型时也能推断出 jsonb 字面量。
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
