package com.acme.order.inventory.application.command;

/**
 * 为订单预占库存。
 */
public record HoldStockCommand(
        long orderId,
        String sku,
        int quantity) {
}
