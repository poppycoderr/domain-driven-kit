package com.acme.order.inventory.domain.acl;

import com.acme.order.inventory.domain.model.Reservation;
import com.acme.order.inventory.domain.model.ReservationId;
import com.ddk.core.repository.GenericRepository;

/**
 * 预占仓储契约。
 */
public interface ReservationRepository extends GenericRepository<Reservation, ReservationId> {
}
