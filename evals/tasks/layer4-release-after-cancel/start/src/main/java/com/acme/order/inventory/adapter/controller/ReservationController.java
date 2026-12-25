package com.acme.order.inventory.adapter.controller;

import com.acme.order.inventory.adapter.controller.request.HoldStockRequest;
import com.acme.order.inventory.application.response.ReservationResponse;
import com.acme.order.inventory.application.service.ReservationService;
import com.ddk.core.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 库存预占接口。
 */
@RestController
@RequestMapping("/reservations")
@RequiredArgsConstructor
public class ReservationController {

    private final ReservationService reservationService;

    @PostMapping
    public ApiResponse<ReservationResponse> hold(@Valid @RequestBody HoldStockRequest request) {
        return ApiResponse.ofSuccess(reservationService.hold(request.toCommand()));
    }

    @GetMapping("/{orderId}")
    public ApiResponse<ReservationResponse> get(@PathVariable("orderId") long orderId) {
        return ApiResponse.ofSuccess(reservationService.get(orderId));
    }

    @PostMapping("/{orderId}/release")
    public ApiResponse<ReservationResponse> release(@PathVariable("orderId") long orderId) {
        return ApiResponse.ofSuccess(reservationService.release(orderId));
    }
}
