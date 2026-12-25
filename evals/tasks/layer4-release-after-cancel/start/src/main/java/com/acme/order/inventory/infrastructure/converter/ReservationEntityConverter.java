package com.acme.order.inventory.infrastructure.converter;

import com.acme.order.inventory.domain.model.Reservation;
import com.acme.order.inventory.domain.model.ReservationId;
import com.acme.order.inventory.domain.model.ReservationStatus;
import com.acme.order.inventory.infrastructure.orm.po.ReservationPO;
import com.ddk.core.mapper.BeanMapper;
import com.ddk.core.mapper.EnhancedMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 持久化对象转预占实体，经由 {@link Reservation#restore} 重建。
 */
@Component
@EnhancedMapper(source = ReservationPO.class, target = Reservation.class)
public class ReservationEntityConverter implements BeanMapper<ReservationPO, Reservation> {

    @Override
    public Reservation map(ReservationPO source) {
        return Reservation.restore(ReservationId.of(source.getOrderId()), source.getSku(), source.getQuantity(),
                ReservationStatus.valueOf(source.getStatus()), source.getVersion());
    }

    @Override
    public List<Reservation> map(List<ReservationPO> sources) {
        return sources.stream().map(this::map).toList();
    }
}
