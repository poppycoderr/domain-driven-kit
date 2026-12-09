package com.acme.order.application.response;

import com.acme.order.domain.model.Member;

/**
 * 会员。
 */
public record MemberResponse(
        String id,
        long points) {

    public static MemberResponse from(Member member) {
        return new MemberResponse(String.valueOf(member.id().value()), member.points());
    }
}
