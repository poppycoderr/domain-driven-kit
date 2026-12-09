package com.acme.order.infrastructure.orm.mapper;

import com.acme.order.infrastructure.orm.po.MemberPO;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 会员表 Mapper。
 */
@Mapper
public interface MemberMapper extends BaseMapper<MemberPO> {
}
