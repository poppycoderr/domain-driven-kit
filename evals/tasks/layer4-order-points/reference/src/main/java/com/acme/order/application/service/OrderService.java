package com.acme.order.application.service;

import com.acme.order.application.command.PlaceOrderCommand;
import com.acme.order.application.response.OrderResponse;
import com.acme.order.domain.acl.MemberRepository;
import com.acme.order.domain.acl.OrderIdGenerator;
import com.acme.order.domain.acl.OrderRepository;
import com.acme.order.domain.error.MemberError;
import com.acme.order.domain.error.OrderError;
import com.acme.order.domain.model.Member;
import com.acme.order.domain.model.MemberId;
import com.acme.order.domain.model.Order;
import com.acme.order.domain.model.OrderId;
import com.ddk.core.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 订单用例：下单、查询、取消。用了积分的订单在同一个事务里扣减或退回会员积分，订单和积分一起提交、一起回滚。
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orders;
    private final MemberRepository members;
    private final OrderIdGenerator idGenerator;

    @Transactional
    public OrderResponse place(PlaceOrderCommand command) {
        Order order = Order.place(idGenerator.nextId(), command.customerId(), command.amount(), command.points());
        if (order.points() > 0) {
            Member member = loadMember(order.customerId());
            member.spendPoints(order.points());
            members.update(member);
        }
        return OrderResponse.from(orders.create(order));
    }

    @Transactional(readOnly = true)
    public OrderResponse get(long id) {
        return OrderResponse.from(load(id));
    }

    @Transactional
    public OrderResponse cancel(long id) {
        Order order = load(id);
        order.cancel();
        if (order.points() > 0) {
            Member member = loadMember(order.customerId());
            member.refundPoints(order.points());
            members.update(member);
        }
        return OrderResponse.from(orders.update(order));
    }

    private Order load(long id) {
        return orders.find(OrderId.of(id)).orElseThrow(() -> new BusinessException(OrderError.ORDER_NOT_FOUND, id));
    }

    private Member loadMember(long id) {
        return members.find(MemberId.of(id)).orElseThrow(() -> new BusinessException(MemberError.MEMBER_NOT_FOUND, id));
    }
}
