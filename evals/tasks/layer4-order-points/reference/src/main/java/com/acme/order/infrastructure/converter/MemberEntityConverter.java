package com.acme.order.infrastructure.converter;

import com.acme.order.domain.model.Member;
import com.acme.order.domain.model.MemberId;
import com.acme.order.infrastructure.orm.po.MemberPO;
import com.ddk.core.mapper.BeanMapper;
import com.ddk.core.mapper.EnhancedMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 持久化对象转会员实体，经由 {@link Member#restore} 重建。
 */
@Component
@EnhancedMapper(source = MemberPO.class, target = Member.class)
public class MemberEntityConverter implements BeanMapper<MemberPO, Member> {

    @Override
    public Member map(MemberPO source) {
        return Member.restore(MemberId.of(source.getId()), source.getPoints(), source.getVersion());
    }

    @Override
    public List<Member> map(List<MemberPO> sources) {
        return sources.stream().map(this::map).toList();
    }
}
