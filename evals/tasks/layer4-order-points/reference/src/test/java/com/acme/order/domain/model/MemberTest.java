package com.acme.order.domain.model;

import com.acme.order.domain.error.MemberError;
import com.acme.order.domain.event.MemberRegisteredEvent;
import org.junit.jupiter.api.Test;

import static com.ddk.test.domain.DdkAssertions.assertThat;
import static com.ddk.test.domain.DdkAssertions.assertThatRejected;
import static org.assertj.core.api.Assertions.assertThat;

class MemberTest {

    @Test
    void registeringAMemberRaisesAnEvent() {
        assertThat(Member.register(MemberId.of(1L), 500L)).hasRaisedExactly(MemberRegisteredEvent.class);
    }

    @Test
    void aMemberCannotStartWithNegativePoints() {
        assertThatRejected(() -> Member.register(MemberId.of(1L), -1L)).withCode(MemberError.INVALID_POINTS);
    }

    @Test
    void pointsAreSpentAndRefunded() {
        Member member = Member.register(MemberId.of(1L), 500L);
        member.spendPoints(200L);
        assertThat(member.points()).isEqualTo(300L);
        member.refundPoints(200L);
        assertThat(member.points()).isEqualTo(500L);
    }

    @Test
    void aMemberCannotSpendMoreThanTheyHave() {
        Member member = Member.register(MemberId.of(1L), 100L);
        assertThatRejected(() -> member.spendPoints(101L)).withCode(MemberError.INSUFFICIENT_POINTS);
        assertThat(member.points()).isEqualTo(100L);
    }

    @Test
    void spentAndRefundedPointsMustBePositive() {
        Member member = Member.register(MemberId.of(1L), 100L);
        assertThatRejected(() -> member.spendPoints(0L)).withCode(MemberError.INVALID_POINTS);
        assertThatRejected(() -> member.refundPoints(-1L)).withCode(MemberError.INVALID_POINTS);
    }
}
