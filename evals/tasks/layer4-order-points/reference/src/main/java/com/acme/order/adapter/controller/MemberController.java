package com.acme.order.adapter.controller;

import com.acme.order.adapter.controller.request.RegisterMemberRequest;
import com.acme.order.application.response.MemberResponse;
import com.acme.order.application.service.MemberService;
import com.ddk.core.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 会员接口。
 */
@RestController
@RequestMapping("/members")
@RequiredArgsConstructor
public class MemberController {

    private final MemberService memberService;

    @PostMapping
    public ApiResponse<MemberResponse> register(@Valid @RequestBody RegisterMemberRequest request) {
        return ApiResponse.ofSuccess(memberService.register(request.toCommand()));
    }

    @GetMapping("/{id}")
    public ApiResponse<MemberResponse> get(@PathVariable("id") long id) {
        return ApiResponse.ofSuccess(memberService.get(id));
    }
}
