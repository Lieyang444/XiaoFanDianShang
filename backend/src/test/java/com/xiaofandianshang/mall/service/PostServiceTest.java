package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.PostDto;
import com.xiaofandianshang.mall.dto.PostSaveRequest;
import com.xiaofandianshang.mall.entity.PostEntity;
import com.xiaofandianshang.mall.repository.PostMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PostServiceTest {

    private PostMapper postMapper;
    private PostService service;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LocalDateTime now = LocalDateTime.of(2026, 12, 31, 13, 45, 0);
    private final LocalDateTime created = LocalDateTime.of(2026, 12, 31, 12, 0, 0);

    @BeforeEach
    void setUp() {
        postMapper = mock(PostMapper.class);
        service = new PostService(postMapper, objectMapper, clock);
    }

    private PostEntity existing(long id, long authorId, String status) {
        return existing(id, authorId, status, "旧正文", "[\"old\"]");
    }

    private PostEntity existing(long id, long authorId, String status, String content, String tagsJson) {
        return PostEntity.builder()
                .id(id)
                .authorId(authorId)
                .title("旧标题")
                .content(content)
                .coverImage("https://example.com/old.png")
                .tags(tagsJson)
                .status(status)
                .createdAt(created)
                .updatedAt(created)
                .build();
    }

    private void assertFieldError(Runnable action, String expectedField) {
        BusinessException ex = assertThrows(BusinessException.class, action::run);
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertNotNull(ex.getFieldErrors());
        assertTrue(ex.getFieldErrors().containsKey(expectedField),
                "expected fieldErrors to contain " + expectedField + " but got " + ex.getFieldErrors());
    }

    private void assertListFieldError(String page, String size, String expectedField) {
        assertFieldError(() -> service.listPublished(page, size), expectedField);
    }

    @Test
    void createDefaultsToDraftAndBindsAuthor() {
        when(postMapper.insert(any(PostEntity.class))).thenAnswer(inv -> {
            PostEntity entity = inv.getArgument(0);
            entity.setId(100L);
            return 1;
        });

        PostDto dto = service.create(7L, new PostSaveRequest(" 我的第一篇文章 ", "# 标题\n\n正文", null, null, null));

        ArgumentCaptor<PostEntity> captor = ArgumentCaptor.forClass(PostEntity.class);
        verify(postMapper).insert(captor.capture());
        PostEntity saved = captor.getValue();
        assertEquals(7L, saved.getAuthorId());
        assertEquals("我的第一篇文章", saved.getTitle());
        assertEquals("# 标题\n\n正文", saved.getContent());
        assertNull(saved.getCoverImage());
        assertEquals("[]", saved.getTags());
        assertEquals("draft", saved.getStatus());
        assertEquals(now, saved.getCreatedAt());
        assertEquals(now, saved.getUpdatedAt());

        assertEquals(100L, dto.id());
        assertEquals(7L, dto.authorId());
        assertEquals("我的第一篇文章", dto.title());
        assertEquals(List.of(), dto.tags());
        assertEquals("draft", dto.status());
        assertEquals(now, dto.createdAt());
        assertEquals(now, dto.updatedAt());
    }

    @Test
    void createWithPublishedStatusTagsAndCover() throws Exception {
        when(postMapper.insert(any(PostEntity.class))).thenAnswer(inv -> {
            PostEntity entity = inv.getArgument(0);
            entity.setId(101L);
            return 1;
        });

        PostDto dto = service.create(7L, new PostSaveRequest("标题", "正文", " https://example.com/cover.png ",
                List.of(" Java ", "Spring"), "published"));

        ArgumentCaptor<PostEntity> captor = ArgumentCaptor.forClass(PostEntity.class);
        verify(postMapper).insert(captor.capture());
        PostEntity saved = captor.getValue();
        assertEquals("https://example.com/cover.png", saved.getCoverImage());
        assertEquals("published", saved.getStatus());
        assertEquals(List.of("Java", "Spring"), dto.tags());
        assertEquals(List.of("Java", "Spring"),
                objectMapper.readValue(saved.getTags(), objectMapper.getTypeFactory().constructCollectionType(List.class, String.class)));
    }

    @Test
    void createAcceptsBoundaryValues() {
        when(postMapper.insert(any(PostEntity.class))).thenAnswer(inv -> {
            PostEntity entity = inv.getArgument(0);
            entity.setId(102L);
            return 1;
        });
        List<String> tags = Collections.nCopies(20, "x".repeat(50));

        PostDto dto = service.create(7L, new PostSaveRequest("x".repeat(200), "a".repeat(100000),
                "https://example.com/" + "x".repeat(480), tags, "published"));

        assertEquals(200, dto.title().length());
        assertEquals(100000, dto.content().length());
        assertEquals(20, dto.tags().size());
        assertEquals("x".repeat(50), dto.tags().get(0));
    }

    @Test
    void createRejectsInvalidFieldsWithoutSideEffects() {
        assertFieldError(() -> service.create(7L, new PostSaveRequest(null, "正文", null, null, null)), "title");
        assertFieldError(() -> service.create(7L, new PostSaveRequest("   ", "正文", null, null, null)), "title");
        assertFieldError(() -> service.create(7L, new PostSaveRequest("x".repeat(201), "正文", null, null, null)), "title");
        assertFieldError(() -> service.create(7L, new PostSaveRequest("标题", null, null, null, null)), "content");
        assertFieldError(() -> service.create(7L, new PostSaveRequest("标题", "   \n\t", null, null, null)), "content");
        assertFieldError(() -> service.create(7L, new PostSaveRequest("标题", "x".repeat(100001), null, null, null)), "content");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", "http://example.com/a.png", null, null)), "coverImage");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", "javascript:alert(1)", null, null)), "coverImage");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", "https://example.com/" + "x".repeat(500), null, null)), "coverImage");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", null, Collections.nCopies(21, "tag"), null)), "tags");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", null, List.of("ok", "  "), null)), "tags");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", null, List.of("x".repeat(51)), null)), "tags");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", null, Arrays.asList("ok", null), null)), "tags");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", null, null, "PUBLISHED")), "status");
        assertFieldError(() -> service.create(7L,
                new PostSaveRequest("标题", "正文", null, null, "archived")), "status");
        verify(postMapper, never()).insert(any(PostEntity.class));

        BusinessException all = assertThrows(BusinessException.class,
                () -> service.create(7L, new PostSaveRequest("", "", "ftp://x", List.of(""), "bad")));
        assertEquals("INVALID_REQUEST", all.getCode());
        assertTrue(all.getFieldErrors().keySet()
                .containsAll(List.of("title", "content", "coverImage", "tags", "status")));
    }

    @Test
    void listPublishedDefaultsPageAndClampsSize() {
        when(postMapper.countPublished()).thenReturn(1L);
        PostEntity published = existing(1L, 7L, "published", "正文", "[\"a\",\"b\"]");
        when(postMapper.findPublishedPage(0, 50)).thenReturn(List.of(published));

        PageResponse<PostDto> page = service.listPublished(null, "999");

        assertEquals(1L, page.total());
        assertEquals(1, page.page());
        assertEquals(50, page.size());
        assertEquals(1, page.items().size());
        PostDto item = page.items().get(0);
        assertEquals(1L, item.id());
        assertEquals(7L, item.authorId());
        assertEquals(List.of("a", "b"), item.tags());
        verify(postMapper).findPublishedPage(0, 50);
    }

    @Test
    void listPublishedReturnsEmptyWithoutQueryWhenNoData() {
        when(postMapper.countPublished()).thenReturn(0L);

        PageResponse<PostDto> page = service.listPublished("2", "10");

        assertTrue(page.items().isEmpty());
        assertEquals(0L, page.total());
        assertEquals(2, page.page());
        assertEquals(10, page.size());
        verify(postMapper, never()).findPublishedPage(anyInt(), anyInt());
    }

    @Test
    void listPublishedComputesOffsetForLaterPages() {
        when(postMapper.countPublished()).thenReturn(25L);
        when(postMapper.findPublishedPage(10, 10)).thenReturn(List.of(existing(2L, 7L, "published")));

        PageResponse<PostDto> page = service.listPublished("2", "10");

        assertEquals(25L, page.total());
        assertEquals(2, page.page());
        assertEquals(10, page.size());
        assertEquals(1, page.items().size());
        verify(postMapper).findPublishedPage(10, 10);
    }

    @Test
    void listPublishedRejectsInvalidPagingParameters() {
        assertListFieldError("0", "20", "page");
        assertListFieldError("-1", "20", "page");
        assertListFieldError("abc", "20", "page");
        assertListFieldError("1", "0", "size");
        assertListFieldError("1", "-5", "size");
        assertListFieldError("1", "xyz", "size");
        verify(postMapper, never()).countPublished();
    }

    @Test
    void getPublishedReturnsPublishedPost() {
        when(postMapper.findById(3L)).thenReturn(existing(3L, 7L, "published", "正文", "[\"t1\"]"));

        PostDto dto = service.getPublished(3L);

        assertEquals(3L, dto.id());
        assertEquals(7L, dto.authorId());
        assertEquals("published", dto.status());
        assertEquals(List.of("t1"), dto.tags());
        assertEquals(created, dto.createdAt());
        assertEquals(created, dto.updatedAt());
    }

    @Test
    void getPublishedTreatsDraftAndMissingAsNotFound() {
        when(postMapper.findById(4L)).thenReturn(existing(4L, 7L, "draft"));
        when(postMapper.findById(5L)).thenReturn(null);

        BusinessException draft = assertThrows(BusinessException.class, () -> service.getPublished(4L));
        BusinessException missing = assertThrows(BusinessException.class, () -> service.getPublished(5L));

        assertEquals(HttpStatus.NOT_FOUND, draft.getStatus());
        assertEquals("NOT_FOUND", draft.getCode());
        assertEquals("文章不存在", draft.getMessage());
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatus());
        assertEquals("NOT_FOUND", missing.getCode());
        assertEquals(draft.getMessage(), missing.getMessage());
    }

    @Test
    void malformedStoredTagsFallBackToEmptyList() {
        when(postMapper.findById(6L)).thenReturn(existing(6L, 7L, "published", "正文", "not-json"));

        PostDto dto = service.getPublished(6L);

        assertEquals(List.of(), dto.tags());
    }

    @Test
    void updateValidatesFieldsBeforeLookup() {
        assertFieldError(() -> service.update(7L, 1L, new PostSaveRequest(" ", "正文", null, null, null)), "title");
        assertFieldError(() -> service.update(7L, 1L, new PostSaveRequest("标题", "正文", null, null, "bad")), "status");
        verify(postMapper, never()).findById(anyLong());
        verify(postMapper, never()).update(any(PostEntity.class));
    }

    @Test
    void updateRejectsMissingAndNonOwner() {
        when(postMapper.findById(1L)).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.update(7L, 1L, new PostSaveRequest("新标题", "新正文", null, null, null)));
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatus());
        assertEquals("NOT_FOUND", missing.getCode());

        PostEntity others = existing(2L, 8L, "published");
        when(postMapper.findById(2L)).thenReturn(others);
        BusinessException forbidden = assertThrows(BusinessException.class,
                () -> service.update(7L, 2L, new PostSaveRequest("新标题", "新正文", null, null, "draft")));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatus());
        assertEquals("FORBIDDEN", forbidden.getCode());
        assertEquals("旧标题", others.getTitle());
        assertEquals("旧正文", others.getContent());
        assertEquals("published", others.getStatus());
        verify(postMapper, never()).update(any(PostEntity.class));
    }

    @Test
    void updateReplacesFieldsAndKeepsStatusWhenOmitted() {
        PostEntity existing = existing(1L, 7L, "published");
        when(postMapper.findById(1L)).thenReturn(existing);

        PostDto dto = service.update(7L, 1L,
                new PostSaveRequest("新标题", "新正文", null, List.of("新标签"), null));

        ArgumentCaptor<PostEntity> captor = ArgumentCaptor.forClass(PostEntity.class);
        verify(postMapper).update(captor.capture());
        PostEntity updated = captor.getValue();
        assertEquals(1L, updated.getId());
        assertEquals(7L, updated.getAuthorId());
        assertEquals("新标题", updated.getTitle());
        assertEquals("新正文", updated.getContent());
        assertNull(updated.getCoverImage());
        assertEquals("[\"新标签\"]", updated.getTags());
        assertEquals("published", updated.getStatus());
        assertEquals(created, updated.getCreatedAt());
        assertEquals(now, updated.getUpdatedAt());

        assertEquals("新标题", dto.title());
        assertEquals(List.of("新标签"), dto.tags());
        assertEquals("published", dto.status());
        assertEquals(created, dto.createdAt());
        assertEquals(now, dto.updatedAt());
    }

    @Test
    void updateChangesStatusWhenProvided() {
        PostEntity existing = existing(1L, 7L, "draft");
        when(postMapper.findById(1L)).thenReturn(existing);

        PostDto dto = service.update(7L, 1L,
                new PostSaveRequest("标题", "正文", "https://example.com/new.png", List.of(), "published"));

        assertEquals("published", dto.status());
        assertEquals("https://example.com/new.png", dto.coverImage());
        assertEquals(List.of(), dto.tags());
        verify(postMapper).update(existing);
    }

    @Test
    void deleteEnforcesOwnershipAndDeletesForOwner() {
        when(postMapper.findById(1L)).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class, () -> service.delete(7L, 1L));
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatus());
        assertEquals("NOT_FOUND", missing.getCode());

        when(postMapper.findById(2L)).thenReturn(existing(2L, 8L, "published"));
        BusinessException forbidden = assertThrows(BusinessException.class, () -> service.delete(7L, 2L));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatus());
        assertEquals("FORBIDDEN", forbidden.getCode());
        verify(postMapper, never()).deleteById(anyLong());

        when(postMapper.findById(3L)).thenReturn(existing(3L, 7L, "published"));
        service.delete(7L, 3L);
        verify(postMapper).deleteById(3L);
    }
}
