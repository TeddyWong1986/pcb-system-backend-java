package com.pcb.leadintelligence.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.auth.domain.OwnerAccount;
import org.apache.ibatis.annotations.Mapper;

/** {@code users} 表访问；只由 {@code auth} 模块的 service 使用。 */
@Mapper
public interface OwnerAccountMapper extends BaseMapper<OwnerAccount> {
}
