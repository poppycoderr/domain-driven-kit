package com.acme.order.inventory.infrastructure.orm.mapper;

import com.acme.order.inventory.infrastructure.orm.po.ReservationPO;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 预占表 Mapper。
 */
@Mapper
public interface ReservationMapper extends BaseMapper<ReservationPO> {
}
