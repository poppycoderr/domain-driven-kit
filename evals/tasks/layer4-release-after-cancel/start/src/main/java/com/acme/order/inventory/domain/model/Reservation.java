package com.acme.order.inventory.domain.model;

import com.ddk.core.domain.AggregateRoot;

/**
 * 一笔订单占用的库存。
 */
public class Reservation extends AggregateRoot<ReservationId> {

    private String sku;
    private int quantity;
    private ReservationStatus status;

    private Reservation() {
    }

    public static Reservation hold(ReservationId id, String sku, int quantity) {
        return restore(id, sku, quantity, ReservationStatus.HELD, null);
    }

    public static Reservation restore(ReservationId id, String sku, int quantity, ReservationStatus status, Long version) {
        Reservation reservation = new Reservation();
        reservation.assignId(id);
        reservation.sku = sku;
        reservation.quantity = quantity;
        reservation.status = status;
        reservation.assignVersion(version);
        return reservation;
    }

    /**
     * 重复释放没有影响。
     */
    public void release() {
        status = ReservationStatus.RELEASED;
    }

    public String sku() {
        return sku;
    }

    public int quantity() {
        return quantity;
    }

    public ReservationStatus status() {
        return status;
    }
}
