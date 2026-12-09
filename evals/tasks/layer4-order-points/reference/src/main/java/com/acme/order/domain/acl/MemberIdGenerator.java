package com.acme.order.domain.acl;

import com.acme.order.domain.model.MemberId;

/**
 * 会员标识生成端口：应用服务在创建会员之前取号。
 */
public interface MemberIdGenerator {

    MemberId nextId();
}
