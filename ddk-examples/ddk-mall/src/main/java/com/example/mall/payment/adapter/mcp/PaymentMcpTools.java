package com.example.mall.payment.adapter.mcp;

import com.example.mall.payment.application.response.PaymentResponse;
import com.example.mall.payment.application.service.PaymentService;
import jakarta.validation.constraints.Positive;
import com.example.mall.platform.CustomerAccess;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * 支付用例的 MCP 工具：查订单的支付情况。发起支付要由顾客本人操作，不开放成工具。
 */
@Component
@RequiredArgsConstructor
public class PaymentMcpTools {

    private final PaymentService paymentService;

    private final CustomerAccess customerAccess;

    @McpTool(name = "get_payment", description = "Get the payment of a customer's order: amount, deadline, channel trade number. "
            + "Status is PENDING, PAID, CLOSED (never paid) or REFUNDED (paid, then the order was cancelled).")
    public PaymentResponse get(
            @McpToolParam(description = "Customer ID") @Positive long customerId,
            @McpToolParam(description = "Order ID, as a string") @NotNull @Pattern(regexp = "\\d{1,19}", message = "must be a number") String orderId) {
        customerAccess.actFor(customerId);
        return paymentService.get(customerId, Long.parseLong(orderId));
    }
}
