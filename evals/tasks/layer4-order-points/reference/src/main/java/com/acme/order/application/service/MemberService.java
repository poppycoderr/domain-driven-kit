package com.acme.order.application.service;

import com.acme.order.application.command.RegisterMemberCommand;
import com.acme.order.application.response.MemberResponse;
import com.acme.order.domain.acl.MemberIdGenerator;
import com.acme.order.domain.acl.MemberRepository;
import com.acme.order.domain.error.MemberError;
import com.acme.order.domain.model.Member;
import com.acme.order.domain.model.MemberId;
import com.ddk.core.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 会员用例：新增、查询。
 */
@Service
@RequiredArgsConstructor
public class MemberService {

    private final MemberRepository members;
    private final MemberIdGenerator idGenerator;

    @Transactional
    public MemberResponse register(RegisterMemberCommand command) {
        return MemberResponse.from(members.create(Member.register(idGenerator.nextId(), command.points())));
    }

    @Transactional(readOnly = true)
    public MemberResponse get(long id) {
        return MemberResponse.from(members.find(MemberId.of(id)).orElseThrow(() -> new BusinessException(MemberError.MEMBER_NOT_FOUND, id)));
    }
}
