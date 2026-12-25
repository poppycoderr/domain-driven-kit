package com.acme.order.inventory.application.response;

import com.acme.order.inventory.domain.model.Reservation;

/**
 * 订单的库存预占。
 */
public record ReservationResponse(
        String orderId,
        String sku,
        int quantity,
        String status) {

    public static ReservationResponse from(Reservation reservation) {
        return new ReservationResponse(String.valueOf(reservation.id().value()), reservation.sku(), reservation.quantity(), reservation.status().name());
    }
}
