package com.pcb.leadintelligence.platform.persistence;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * PostgreSQL {@code uuid} 列的读写处理器。
 *
 * <p>为什么自定义而不是 MyBatis 内置：内置 {@code UUIDTypeHandler} 只按「Java 类型 + JdbcType.OTHER」
 * 注册，MyBatis-Plus 构建 {@code autoResultMap} 时按属性默认 jdbcType 查不到处理器，
 * 直接抛 {@code No typehandler found for property ...}。这里显式声明映射，
 * 让 {@code @TableField(typeHandler = UuidTypeHandler.class)} 指向的每一条读写路径都确定可用。
 *
 * <p>写：{@code setObject} 交给驱动绑定 {@code java.util.UUID}；读：{@code getObject} 直接取回 UUID。
 */
@MappedTypes(UUID.class)
@MappedJdbcTypes(value = JdbcType.OTHER, includeNullJdbcType = true)
public class UuidTypeHandler extends BaseTypeHandler<UUID> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, UUID parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setObject(i, parameter);
    }

    @Override
    public UUID getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getObject(columnName, UUID.class);
    }

    @Override
    public UUID getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getObject(columnIndex, UUID.class);
    }

    @Override
    public UUID getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getObject(columnIndex, UUID.class);
    }
}
