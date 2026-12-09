package com.acme.order.infrastructure.acl.impl;

import com.acme.order.domain.acl.MemberIdGenerator;
import com.acme.order.domain.model.MemberId;
import com.baomidou.mybatisplus.core.incrementer.IdentifierGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 用 MyBatis starter 注册的雪花生成器取号，遵循 ddk.mybatis.worker-id 与 datacenter-id。
 */
@Component
@RequiredArgsConstructor
public class SnowflakeMemberIdGenerator implements MemberIdGenerator {

    private final IdentifierGenerator idGenerator;

    @Override
    public MemberId nextId() {
        return MemberId.of(idGenerator.nextId(null).longValue());
    }
}
