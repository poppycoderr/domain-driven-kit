package com.ddk.mcp.starter.internal;

/**
 * 交给 Spring AI 的工具错误。消息以错误码开头（如 {@code USER_NOT_FOUND: 用户不存在：42}），模型可以据此判断是否重试或换一种做法。
 */
public class McpToolException extends RuntimeException {

    /**
     * Spring AI 把「异常的消息 + 换行 + 根因的消息」交给模型，没有根因时同一句话会出现两遍，所以给一个消息为空的根因。
     */
    private static final Throwable NO_DETAILS = new RuntimeException("", null, false, false) {
    };

    public McpToolException(String message) {
        super(message, NO_DETAILS, false, false);
    }
}
