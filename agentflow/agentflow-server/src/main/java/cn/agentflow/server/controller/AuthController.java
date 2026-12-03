package cn.agentflow.server.controller;

import cn.agentflow.api.dto.ApiResponse;
import cn.agentflow.api.dto.LoginRequest;
import cn.agentflow.api.dto.LoginResponse;
import cn.agentflow.core.entity.AfMember;
import cn.agentflow.core.mapper.AfMemberMapper;
import cn.agentflow.server.auth.AuthContext;
import cn.agentflow.server.auth.JwtTokenService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AfMemberMapper memberMapper;
    private final JwtTokenService jwtTokenService;

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        AfMember member = memberMapper.findByUsername(req.getUsername().trim());
        if (member == null || !jwtTokenService.verifyPassword(req.getPassword(), member.getPasswordHash())) {
            throw new IllegalArgumentException("用户名或密码错误（演示账号密码均为 123456）");
        }
        String token = jwtTokenService.issueToken(member);
        return ApiResponse.ok(LoginResponse.builder()
            .token(token)
            .memberId(member.getId())
            .username(member.getUsername())
            .displayName(member.getDisplayName())
            .role(member.getRole())
            .avatarColor(member.getAvatarColor())
            .build());
    }

    @GetMapping("/me")
    public ApiResponse<JwtTokenService.AuthUser> me() {
        return ApiResponse.ok(AuthContext.get());
    }
}
