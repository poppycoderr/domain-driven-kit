package com.acme.order.domain.event;

import com.acme.order.domain.model.MemberId;
import com.ddk.core.domain.DomainEvent;

import java.time.Instant;

/**
 * 会员已新增。
 */
public record MemberRegisteredEvent(
        MemberId memberId,
        Instant occurredOn) implements DomainEvent {

    public MemberRegisteredEvent(MemberId memberId) {
        this(memberId, Instant.now());
    }
}
