package com.acme.order.sales.application.command;

/**
 * 下单。
 */
public record PlaceOrderCommand(
        long customerId,
        long amount) {
}
