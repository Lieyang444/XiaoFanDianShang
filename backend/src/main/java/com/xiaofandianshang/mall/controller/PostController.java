package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.PostListResponse;
import com.xiaofandianshang.mall.dto.PostResponse;
import com.xiaofandianshang.mall.dto.PostSaveRequest;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.BusinessException;
import com.xiaofandianshang.mall.service.PostService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
@Tag(name = "文章", description = "文章公开列表与详情（仅返回已发布），写操作需登录（Bearer）且仅作者可改删")
public class PostController {

    private final PostService postService;

    @GetMapping
    @Operation(summary = "文章列表", description = "公开接口，仅返回 status=published；page 从 1 起、size 默认 20，超过 50 钳制为 50")
    public PostListResponse list(
            @Parameter(description = "页码，从 1 开始") @RequestParam(required = false) String page,
            @Parameter(description = "每页数量，默认 20，最大 50") @RequestParam(required = false) String size) {
        return new PostListResponse(postService.listPublished(page, size));
    }

    @GetMapping("/{id}")
    @Operation(summary = "文章详情", description = "公开接口，仅返回已发布文章；草稿或不存在统一返回 404 NOT_FOUND")
    public PostResponse getById(@Parameter(description = "文章 ID") @PathVariable Long id) {
        return new PostResponse(postService.getPublished(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建文章", description = "需登录并携带 Idempotency-Key；authorId 取自登录用户，status 缺省 draft")
    public PostResponse create(@AuthenticationPrincipal UserPrincipal principal,
                               @RequestBody PostSaveRequest request) {
        return new PostResponse(postService.create(currentUserId(principal), request));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新文章", description = "需登录并携带 Idempotency-Key；仅作者本人可更新，PUT 全量替换（status 省略保持原值）")
    public PostResponse update(@AuthenticationPrincipal UserPrincipal principal,
                               @Parameter(description = "文章 ID") @PathVariable Long id,
                               @RequestBody PostSaveRequest request) {
        return new PostResponse(postService.update(currentUserId(principal), id, request));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "删除文章", description = "需登录并携带 Idempotency-Key；仅作者本人可删除，成功返回 204")
    public void delete(@AuthenticationPrincipal UserPrincipal principal,
                       @Parameter(description = "文章 ID") @PathVariable Long id) {
        postService.delete(currentUserId(principal), id);
    }

    private Long currentUserId(UserPrincipal principal) {
        if (principal == null) {
            throw BusinessException.unauthorized("未登录或登录已过期");
        }
        return principal.getId();
    }
}
