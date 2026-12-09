package com.acme.order.infrastructure.converter;

import com.acme.order.domain.model.Member;
import com.acme.order.infrastructure.orm.po.MemberPO;
import com.ddk.core.mapper.BeanMapper;
import com.ddk.core.mapper.EnhancedMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 会员实体转持久化对象。
 */
@Component
@EnhancedMapper(source = Member.class, target = MemberPO.class)
public class MemberPoConverter implements BeanMapper<Member, MemberPO> {

    @Override
    public MemberPO map(Member source) {
        MemberPO po = new MemberPO();
        po.setId(source.id().value());
        po.setPoints(source.points());
        po.setVersion(source.version());
        return po;
    }

    @Override
    public List<MemberPO> map(List<Member> sources) {
        return sources.stream().map(this::map).toList();
    }
}
