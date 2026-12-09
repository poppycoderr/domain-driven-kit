package com.acme.order.infrastructure.acl.impl;

import com.acme.order.domain.acl.MemberRepository;
import com.acme.order.domain.model.Member;
import com.acme.order.domain.model.MemberId;
import com.acme.order.infrastructure.orm.mapper.MemberMapper;
import com.acme.order.infrastructure.orm.po.MemberPO;
import com.ddk.mybatis.repository.GenericRepositoryImpl;
import org.springframework.stereotype.Repository;

/**
 * 会员仓储实现。
 */
@Repository
public class MemberRepositoryImpl extends GenericRepositoryImpl<Member, MemberId, MemberPO, MemberMapper> implements MemberRepository {
}
