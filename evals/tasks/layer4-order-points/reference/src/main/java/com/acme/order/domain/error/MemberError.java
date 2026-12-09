package com.acme.order.domain.error;

import com.ddk.core.exception.ErrorCode;

/**
 * 会员域错误码。
 */
public enum MemberError implements ErrorCode {
    MEMBER_NOT_FOUND("会员不存在：{0}"),
    INVALID_POINTS("积分必须是正数：{0}"),
    INSUFFICIENT_POINTS("积分不足：现有 {0}，需要 {1}");

    private final String message;

    MemberError(String message) {
        this.message = message;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
