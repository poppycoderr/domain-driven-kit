package com.acme.order.adapter.controller.request;

import com.acme.order.application.command.PlaceOrderCommand;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * 下单请求。{@code points} 是这笔订单用掉的积分，不传视为 0。
 */
public record PlaceOrderRequest(
        @NotNull @Positive Long customerId,
        @NotNull @Positive Long amount,
        @PositiveOrZero Long points) {

    public PlaceOrderCommand toCommand() {
        return new PlaceOrderCommand(customerId, amount, points == null ? 0 : points);
    }
}
