package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.PostDto;
import com.xiaofandianshang.mall.dto.PostSaveRequest;
import com.xiaofandianshang.mall.entity.PostEntity;
import com.xiaofandianshang.mall.repository.PostMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class PostService {

    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_PUBLISHED = "published";
    public static final Set<String> STATUSES = Set.of(STATUS_DRAFT, STATUS_PUBLISHED);

    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 50;
    private static final int TITLE_MAX = 200;
    private static final int CONTENT_MAX = 100_000;
    private static final int COVER_MAX = 500;
    private static final int MAX_TAGS = 20;
    private static final int TAG_MAX = 50;
    private static final int MAX_FIELD_ERRORS = 20;

    private final PostMapper postMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /**
     * 公开列表：仅返回已发布文章；size 超过上限钳制为 50，非法分页参数返回字段级错误。
     */
    public PageResponse<PostDto> listPublished(String pageRaw, String sizeRaw) {
        Map<String, String> errors = new LinkedHashMap<>();
        int currentPage = parsePositiveInt(pageRaw, DEFAULT_PAGE, "page", errors);
        int pageSize = parsePositiveInt(sizeRaw, DEFAULT_PAGE_SIZE, "size", errors);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }
        pageSize = Math.min(pageSize, MAX_PAGE_SIZE);
        long total = postMapper.countPublished();
        if (total == 0) {
            return new PageResponse<>(List.of(), 0, currentPage, pageSize);
        }
        long offsetLong = (long) (currentPage - 1) * pageSize;
        if (offsetLong > Integer.MAX_VALUE) {
            return new PageResponse<>(List.of(), total, currentPage, pageSize);
        }
        List<PostEntity> rows = postMapper.findPublishedPage((int) offsetLong, pageSize);
        return new PageResponse<>(rows.stream().map(this::toDto).toList(), total, currentPage, pageSize);
    }

    /**
     * 公开详情：草稿与不存在统一返回 404，避免泄露草稿存在性。
     */
    public PostDto getPublished(Long id) {
        PostEntity post = postMapper.findById(id);
        if (post == null || !STATUS_PUBLISHED.equals(post.getStatus())) {
            throw BusinessException.notFound("文章不存在");
        }
        return toDto(post);
    }

    @Transactional
    public PostDto create(Long authorId, PostSaveRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        ValidatedFields fields = validate(request, STATUS_DRAFT, errors);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        PostEntity post = PostEntity.builder()
                .authorId(authorId)
                .title(fields.title())
                .content(fields.content())
                .coverImage(fields.coverImage())
                .tags(writeTags(fields.tags()))
                .status(fields.status())
                .createdAt(now)
                .updatedAt(now)
                .build();
        postMapper.insert(post);
        return toDto(post);
    }

    /**
     * 全量更新：判定序为字段校验 → 404（不存在）→ 403（非作者）；
     * status 省略/空白保持原值，coverImage 与 tags 省略即清空。
     */
    @Transactional
    public PostDto update(Long userId, Long id, PostSaveRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        ValidatedFields fields = validate(request, null, errors);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }
        PostEntity existing = postMapper.findById(id);
        if (existing == null) {
            throw BusinessException.notFound("文章不存在");
        }
        if (!existing.getAuthorId().equals(userId)) {
            throw BusinessException.forbidden("只能修改自己的文章");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        existing.setTitle(fields.title());
        existing.setContent(fields.content());
        existing.setCoverImage(fields.coverImage());
        existing.setTags(writeTags(fields.tags()));
        if (fields.status() != null) {
            existing.setStatus(fields.status());
        }
        existing.setUpdatedAt(now);
        postMapper.update(existing);
        return toDto(existing);
    }

    @Transactional
    public void delete(Long userId, Long id) {
        PostEntity existing = postMapper.findById(id);
        if (existing == null) {
            throw BusinessException.notFound("文章不存在");
        }
        if (!existing.getAuthorId().equals(userId)) {
            throw BusinessException.forbidden("只能删除自己的文章");
        }
        postMapper.deleteById(id);
    }

    private ValidatedFields validate(PostSaveRequest request, String defaultStatus, Map<String, String> errors) {
        String title = request.title() == null ? "" : request.title().trim();
        if (title.isEmpty() || codePoints(title) > TITLE_MAX) {
            putError(errors, "title", "标题长度需为 1-" + TITLE_MAX + " 个字符");
        }
        String content = request.content();
        if (content == null || content.isBlank()) {
            putError(errors, "content", "正文不能为空");
        } else if (codePoints(content) > CONTENT_MAX) {
            putError(errors, "content", "正文不能超过 " + CONTENT_MAX + " 个字符");
        }
        String coverImage = validateCover(request.coverImage(), errors);
        List<String> tags = validateTags(request.tags(), errors);
        String status = normalizeStatus(request.status(), defaultStatus, errors);
        return new ValidatedFields(title, content, coverImage, tags, status);
    }

    private String validateCover(String raw, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cover = raw.trim();
        if (codePoints(cover) > COVER_MAX || !isValidHttpsUrl(cover)) {
            putError(errors, "coverImage", "封面地址需为 https:// 开头的有效地址（不超过 " + COVER_MAX + " 个字符）");
            return null;
        }
        return cover;
    }

    private List<String> validateTags(List<String> raw, Map<String, String> errors) {
        if (raw == null) {
            return List.of();
        }
        if (raw.size() > MAX_TAGS) {
            putError(errors, "tags", "标签最多 " + MAX_TAGS + " 个");
            return List.of();
        }
        List<String> normalized = new ArrayList<>();
        for (String tag : raw) {
            String trimmed = tag == null ? "" : tag.trim();
            if (trimmed.isEmpty() || codePoints(trimmed) > TAG_MAX) {
                putError(errors, "tags", "每个标签需为 1-" + TAG_MAX + " 个字符的非空文本");
                return List.of();
            }
            normalized.add(trimmed);
        }
        return normalized;
    }

    private String normalizeStatus(String raw, String defaultStatus, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return defaultStatus;
        }
        String value = raw.trim();
        if (!STATUSES.contains(value)) {
            putError(errors, "status", "文章状态只能为 draft/published");
            return null;
        }
        return value;
    }

    private int parsePositiveInt(String raw, int defaultValue, String field, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < 1) {
                putError(errors, field, "必须大于等于 1");
                return defaultValue;
            }
            return value;
        } catch (NumberFormatException ex) {
            putError(errors, field, "必须为整数");
            return defaultValue;
        }
    }

    private boolean isValidHttpsUrl(String url) {
        if (url.length() > COVER_MAX) {
            return false;
        }
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private List<String> parseTags(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() { });
            return parsed == null ? List.of() : parsed;
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private String writeTags(List<String> tags) {
        try {
            return objectMapper.writeValueAsString(tags == null ? List.of() : tags);
        } catch (JsonProcessingException ex) {
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
    }

    private PostDto toDto(PostEntity post) {
        return new PostDto(
                post.getId(),
                post.getAuthorId(),
                post.getTitle(),
                post.getContent(),
                post.getCoverImage(),
                parseTags(post.getTags()),
                post.getStatus(),
                post.getCreatedAt(),
                post.getUpdatedAt());
    }

    private BusinessException validationFailed(Map<String, String> errors) {
        return BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
    }

    private void putError(Map<String, String> errors, String field, String message) {
        if (errors.size() < MAX_FIELD_ERRORS) {
            errors.putIfAbsent(field, message);
        }
    }

    private int codePoints(String value) {
        return value.codePointCount(0, value.length());
    }

    private record ValidatedFields(String title, String content, String coverImage, List<String> tags, String status) {
    }
}
