package com.acme.order.inventory.infrastructure.converter;

import com.acme.order.inventory.domain.model.Reservation;
import com.acme.order.inventory.infrastructure.orm.po.ReservationPO;
import com.ddk.core.mapper.BeanMapper;
import com.ddk.core.mapper.EnhancedMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 预占实体转持久化对象。
 */
@Component
@EnhancedMapper(source = Reservation.class, target = ReservationPO.class)
public class ReservationPoConverter implements BeanMapper<Reservation, ReservationPO> {

    @Override
    public ReservationPO map(Reservation source) {
        ReservationPO po = new ReservationPO();
        po.setOrderId(source.id().value());
        po.setSku(source.sku());
        po.setQuantity(source.quantity());
        po.setStatus(source.status().name());
        po.setVersion(source.version());
        return po;
    }

    @Override
    public List<ReservationPO> map(List<Reservation> sources) {
        return sources.stream().map(this::map).toList();
    }
}
