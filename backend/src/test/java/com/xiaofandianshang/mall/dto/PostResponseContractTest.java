package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaofandianshang.mall.config.JacksonConfig;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PostResponseContractTest {

    private final ObjectMapper objectMapper = buildObjectMapper();

    private ObjectMapper buildObjectMapper() {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        new JacksonConfig().utc8LocalDateTimeCustomizer().customize(builder);
        return builder.build();
    }

    private PostDto dto() {
        return new PostDto(10L, 7L, "标题", "# 正文", "https://example.com/cover.png",
                List.of("Java", "Spring"), "published",
                LocalDateTime.of(2026, 12, 31, 13, 45, 0),
                LocalDateTime.of(2026, 12, 31, 14, 0, 0));
    }

    private List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void postResponseUsesBaseResponseEnvelopeAndDtoShape() throws Exception {
        assertTrue(BaseResponse.class.isAssignableFrom(PostResponse.class));
        assertTrue(BaseResponse.class.isAssignableFrom(PostListResponse.class));

        ObjectNode json = (ObjectNode) objectMapper.readTree(objectMapper.writeValueAsString(new PostResponse(dto())));

        assertEquals(List.of("code", "message", "data"), fieldNames(json));
        assertEquals("OK", json.path("code").asText());
        assertEquals("success", json.path("message").asText());
        assertFalse(json.has("error"));

        JsonNode data = json.path("data");
        assertEquals(List.of("id", "authorId", "title", "content", "coverImage", "tags", "status",
                "createdAt", "updatedAt"), fieldNames(data));
        assertEquals(10L, data.path("id").asLong());
        assertEquals(7L, data.path("authorId").asLong());
        assertEquals("标题", data.path("title").asText());
        assertEquals("# 正文", data.path("content").asText());
        assertEquals("https://example.com/cover.png", data.path("coverImage").asText());
        assertTrue(data.path("tags").isArray());
        assertEquals(2, data.path("tags").size());
        assertEquals("Java", data.path("tags").get(0).asText());
        assertEquals("published", data.path("status").asText());
        assertEquals("2026-12-31T13:45:00.000+08:00", data.path("createdAt").asText());
        assertEquals("2026-12-31T14:00:00.000+08:00", data.path("updatedAt").asText());
    }

    @Test
    void postListResponseWrapsPageResponseInBaseResponseEnvelope() throws Exception {
        PostListResponse response = new PostListResponse(new PageResponse<>(List.of(dto()), 1L, 2, 10));

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(response));

        assertEquals(List.of("code", "message", "data"), fieldNames(json));
        assertEquals("OK", json.path("code").asText());
        assertEquals("success", json.path("message").asText());
        JsonNode data = json.path("data");
        assertEquals(List.of("items", "total", "page", "size"), fieldNames(data));
        assertEquals(1L, data.path("total").asLong());
        assertEquals(2, data.path("page").asInt());
        assertEquals(10, data.path("size").asInt());
        assertEquals(10L, data.path("items").get(0).path("id").asLong());
    }
}
