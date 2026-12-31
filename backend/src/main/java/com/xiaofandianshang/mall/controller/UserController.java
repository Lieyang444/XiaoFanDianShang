package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.UserResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.AuthRequestParser;
import com.xiaofandianshang.mall.service.AuthService;
import com.xiaofandianshang.mall.service.AvatarStorageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
@Tag(name = "用户", description = "当前登录用户资料、头像与注销（需登录）")
public class UserController {

    private final AuthService authService;
    private final AuthRequestParser requestParser;
    private final AvatarStorageService avatarStorageService;

    @GetMapping("/me")
    @Operation(summary = "获取当前用户信息", description = "返回昵称、头像与脱敏手机号")
    public UserResponse me(@AuthenticationPrincipal UserPrincipal principal) {
        return authService.me(principal.getId());
    }

    @PutMapping("/me")
    @Operation(summary = "更新当前用户资料", description = "请求体 { nickname?, avatarUrl?, phone? }，至少提供一个字段")
    public UserResponse updateProfile(@AuthenticationPrincipal UserPrincipal principal,
                                      HttpServletRequest request) {
        return authService.updateProfile(principal.getId(), requestParser.parseUpdateProfile(request));
    }

    @PostMapping(value = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "上传头像", description = "multipart 字段 file；≤2MB，仅支持 JPEG/PNG/WebP，返回更新后的用户信息")
    public UserResponse uploadAvatar(@AuthenticationPrincipal UserPrincipal principal,
                                     @RequestPart(value = "file", required = false) MultipartFile file) {
        String avatarUrl = avatarStorageService.store(file);
        try {
            return authService.updateAvatarUrl(principal.getId(), avatarUrl);
        } catch (RuntimeException ex) {
            avatarStorageService.deleteQuietly(avatarUrl);
            throw ex;
        }
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "注销当前账号")
    public void deleteAccount(@AuthenticationPrincipal UserPrincipal principal) {
        authService.deleteAccount(principal.getId());
    }
}
