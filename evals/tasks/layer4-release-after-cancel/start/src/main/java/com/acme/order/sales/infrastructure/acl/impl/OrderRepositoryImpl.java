package com.acme.order.sales.infrastructure.acl.impl;

import com.acme.order.sales.domain.acl.OrderRepository;
import com.acme.order.sales.domain.model.Order;
import com.acme.order.sales.domain.model.OrderId;
import com.acme.order.sales.infrastructure.orm.mapper.OrderMapper;
import com.acme.order.sales.infrastructure.orm.po.OrderPO;
import com.ddk.mybatis.repository.GenericRepositoryImpl;
import org.springframework.stereotype.Repository;

/**
 * 订单仓储实现。
 */
@Repository
public class OrderRepositoryImpl extends GenericRepositoryImpl<Order, OrderId, OrderPO, OrderMapper> implements OrderRepository {
}
