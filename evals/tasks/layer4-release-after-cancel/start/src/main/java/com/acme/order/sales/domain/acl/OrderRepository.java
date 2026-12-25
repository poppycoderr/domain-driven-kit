package com.acme.order.sales.domain.acl;

import com.acme.order.sales.domain.model.Order;
import com.acme.order.sales.domain.model.OrderId;
import com.ddk.core.repository.GenericRepository;

/**
 * 订单仓储契约。
 */
public interface OrderRepository extends GenericRepository<Order, OrderId> {
}
