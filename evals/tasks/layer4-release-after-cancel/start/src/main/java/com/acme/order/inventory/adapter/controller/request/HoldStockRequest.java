package com.acme.order.inventory.adapter.controller.request;

import com.acme.order.inventory.application.command.HoldStockCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 预占请求。
 */
public record HoldStockRequest(
        @NotNull @Positive Long orderId,
        @NotBlank String sku,
        @NotNull @Positive Integer quantity) {

    public HoldStockCommand toCommand() {
        return new HoldStockCommand(orderId, sku, quantity);
    }
}
