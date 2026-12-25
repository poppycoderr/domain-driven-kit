package com.acme.order.inventory.application.service;

import com.acme.order.inventory.application.command.HoldStockCommand;
import com.acme.order.inventory.application.response.ReservationResponse;
import com.acme.order.inventory.domain.acl.ReservationRepository;
import com.acme.order.inventory.domain.error.ReservationError;
import com.acme.order.inventory.domain.model.Reservation;
import com.acme.order.inventory.domain.model.ReservationId;
import com.acme.order.sales.application.service.OrderStatusQuery;
import com.ddk.core.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 预占用例：预占、查询、释放。
 */
@Service
@RequiredArgsConstructor
public class ReservationService {

    private final ReservationRepository reservations;
    private final OrderStatusQuery orderStatus;

    @Transactional
    public ReservationResponse hold(HoldStockCommand command) {
        return ReservationResponse.from(reservations.create(Reservation.hold(ReservationId.of(command.orderId()), command.sku(), command.quantity())));
    }

    @Transactional(readOnly = true)
    public ReservationResponse get(long orderId) {
        return ReservationResponse.from(load(orderId));
    }

    @Transactional
    public ReservationResponse release(long orderId) {
        Reservation reservation = load(orderId);
        if (!orderStatus.isCancelled(orderId)) {
            throw new BusinessException(ReservationError.ORDER_NOT_CANCELLED, orderId);
        }
        reservation.release();
        return ReservationResponse.from(reservations.update(reservation));
    }

    private Reservation load(long orderId) {
        return reservations.find(ReservationId.of(orderId)).orElseThrow(() -> new BusinessException(ReservationError.RESERVATION_NOT_FOUND, orderId));
    }
}
