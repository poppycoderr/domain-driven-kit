package com.acme.order.domain.acl;

import com.acme.order.domain.model.Member;
import com.acme.order.domain.model.MemberId;
import com.ddk.core.repository.GenericRepository;

/**
 * 会员仓储契约。
 */
public interface MemberRepository extends GenericRepository<Member, MemberId> {
}
