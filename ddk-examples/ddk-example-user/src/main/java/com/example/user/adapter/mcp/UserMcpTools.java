package com.example.user.adapter.mcp;

import com.example.user.application.command.RegisterUserCommand;
import com.example.user.application.response.UserResponse;
import com.example.user.application.service.UserService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * 用户用例的 MCP 工具。与 {@code UserController} 同属适配层：校验入参、转成命令交给应用服务，不写业务判断，也不接触仓储。
 * <p>
 * 两个写工具不带 {@code requestId}：用户名唯一，重试注册得到 {@code USERNAME_TAKEN}，不会多出一个用户；停用本身可以重复执行。
 * 没有这种领域规则兜底的写工具，见 ddk-mall 的 {@code cancel_order}：带 {@code requestId} 并标上 {@code @Idempotent}。
 * <p>
 * 标识用字符串：雪花 ID 超出 JavaScript 能精确表示的整数，用数字的话，JavaScript 写的 MCP 客户端会改掉末几位，查到的是另一个 ID。
 */
@Component
@RequiredArgsConstructor
public class UserMcpTools {

    private final UserService userService;

    @McpTool(name = "register_user", description = "Register a new user. Usernames must be unique.")
    public UserResponse register(
            @McpToolParam(description = "Username, 4 to 20 characters") @NotBlank @Size(min = 4, max = 20) String username,
            @McpToolParam(description = "Password with letters and digits, 8 to 64 characters")
            @NotBlank @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).{8,64}$", message = "must contain letters and digits, 8 to 64 characters")
            String password,
            @McpToolParam(description = "Gender code: 0 male, 1 female") @NotNull Integer gender,
            @McpToolParam(description = "Mainland China mobile number") @NotBlank String phoneNumber,
            @McpToolParam(description = "Email address", required = false) @Nullable String email) {
        return userService.register(new RegisterUserCommand(username, password, gender, phoneNumber, email));
    }

    @McpTool(name = "get_user", description = "Get a user by ID. The phone number is masked.")
    public UserResponse get(@McpToolParam(description = "User ID, as a string") @NotNull @Pattern(regexp = "\\d{1,19}", message = "must be a number") String id) {
        return userService.get(Long.parseLong(id));
    }

    @McpTool(name = "disable_user", description = "Disable a user so they can no longer sign in. Disabling twice has no effect.")
    public String disable(
            @McpToolParam(description = "User ID, as a string") @NotNull @Pattern(regexp = "\\d{1,19}", message = "must be a number") String id,
            @McpToolParam(description = "Why the user is disabled", required = false) @Nullable String reason) {
        userService.disable(Long.parseLong(id), reason);
        return "User " + id + " disabled";
    }
}
