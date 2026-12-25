package com.acme.order.inventory.infrastructure.acl.impl;

import com.acme.order.inventory.domain.acl.ReservationRepository;
import com.acme.order.inventory.domain.model.Reservation;
import com.acme.order.inventory.domain.model.ReservationId;
import com.acme.order.inventory.infrastructure.orm.mapper.ReservationMapper;
import com.acme.order.inventory.infrastructure.orm.po.ReservationPO;
import com.ddk.mybatis.repository.GenericRepositoryImpl;
import org.springframework.stereotype.Repository;

/**
 * 预占仓储实现。
 */
@Repository
public class ReservationRepositoryImpl extends GenericRepositoryImpl<Reservation, ReservationId, ReservationPO, ReservationMapper>
        implements ReservationRepository {
}
