package com.acme.order.domain.model;

import com.acme.order.domain.error.MemberError;
import com.acme.order.domain.event.MemberRegisteredEvent;
import com.ddk.core.domain.AggregateRoot;
import com.ddk.core.exception.BusinessException;

/**
 * 会员聚合根，持有积分余额。积分不会小于 0。
 */
public class Member extends AggregateRoot<MemberId> {

    private long points;

    private Member() {
    }

    public static Member register(MemberId id, long points) {
        if (points < 0) {
            throw new BusinessException(MemberError.INVALID_POINTS, points);
        }
        Member member = new Member();
        member.assignId(id);
        member.points = points;
        member.registerEvent(new MemberRegisteredEvent(id));
        return member;
    }

    public static Member restore(MemberId id, long points, Long version) {
        Member member = new Member();
        member.assignId(id);
        member.points = points;
        member.assignVersion(version);
        return member;
    }

    public void spendPoints(long amount) {
        requirePositive(amount);
        if (amount > points) {
            throw new BusinessException(MemberError.INSUFFICIENT_POINTS, points, amount);
        }
        points -= amount;
    }

    public void refundPoints(long amount) {
        requirePositive(amount);
        points += amount;
    }

    public long points() {
        return points;
    }

    private static void requirePositive(long amount) {
        if (amount <= 0) {
            throw new BusinessException(MemberError.INVALID_POINTS, amount);
        }
    }
}
