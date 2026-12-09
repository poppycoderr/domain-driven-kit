package com.acme.order.domain.model;

import com.ddk.core.domain.Identifier;

/**
 * 会员标识。
 */
public final class MemberId extends Identifier<Long> {

    private MemberId(Long value) {
        super(value);
        if (value <= 0) {
            throw new IllegalArgumentException("MemberId must be positive, got " + value);
        }
    }

    public static MemberId of(Long value) {
        return new MemberId(value);
    }
}
