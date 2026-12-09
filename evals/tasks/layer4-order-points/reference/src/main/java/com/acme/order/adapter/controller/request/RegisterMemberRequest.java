package com.acme.order.adapter.controller.request;

import com.acme.order.application.command.RegisterMemberCommand;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * 新增会员请求。
 */
public record RegisterMemberRequest(
        @NotNull @PositiveOrZero Long points) {

    public RegisterMemberCommand toCommand() {
        return new RegisterMemberCommand(points);
    }
}
