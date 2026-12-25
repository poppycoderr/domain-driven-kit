package com.acme.order.inventory.domain.error;

import com.ddk.core.exception.ErrorCode;

/**
 * 库存域错误码。
 */
public enum ReservationError implements ErrorCode {
    RESERVATION_NOT_FOUND("订单没有预占库存：{0}");

    private final String message;

    ReservationError(String message) {
        this.message = message;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
