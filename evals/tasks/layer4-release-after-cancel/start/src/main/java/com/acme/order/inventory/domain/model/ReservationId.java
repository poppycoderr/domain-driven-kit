package com.acme.order.inventory.domain.model;

import com.ddk.core.domain.Identifier;

/**
 * 预占标识，与订单标识取同一个值：一笔订单只有一份预占。
 */
public final class ReservationId extends Identifier<Long> {

    private ReservationId(Long value) {
        super(value);
    }

    public static ReservationId of(Long orderId) {
        return new ReservationId(orderId);
    }
}
