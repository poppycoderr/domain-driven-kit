package com.acme.order.sales.application.service;

import com.acme.order.sales.domain.acl.OrderRepository;
import com.acme.order.sales.domain.model.OrderId;
import com.acme.order.sales.domain.model.OrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 销售上下文公开给其他上下文的查询。只回答问题，不交出订单对象。
 */
@Service
@RequiredArgsConstructor
public class OrderStatusQuery {

    private final OrderRepository orders;

    /**
     * 订单不存在时为 false。
     */
    @Transactional(readOnly = true)
    public boolean isCancelled(long orderId) {
        return orders.find(OrderId.of(orderId)).map(order -> order.status() == OrderStatus.CANCELLED).orElse(false);
    }
}
