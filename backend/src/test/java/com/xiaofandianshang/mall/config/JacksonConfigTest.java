package com.xiaofandianshang.mall.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JacksonConfigTest {

    private final ObjectMapper mapper = buildMapper();

    private static ObjectMapper buildMapper() {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        new JacksonConfig().utc8LocalDateTimeCustomizer().customize(builder);
        return builder.build();
    }

    @Test
    void serializesLocalDateTimeAsUtc8Iso8601() throws Exception {
        String json = mapper.writeValueAsString(LocalDateTime.of(2026, 12, 31, 13, 45, 0, 123_000_000));
        assertEquals("\"2026-12-31T13:45:00.123+08:00\"", json);
    }

    @Test
    void parsesIntegralCents() throws Exception {
        ProductSaveRequest request = mapper.readValue(
                "{\"title\":\"鼠标\",\"priceCents\":7900,\"stock\":10}", ProductSaveRequest.class);
        assertEquals(7900L, request.priceCents());
    }

    @Test
    void rejectsDecimalAndStringCents() {
        assertThrows(JsonProcessingException.class, () -> mapper.readValue(
                "{\"title\":\"鼠标\",\"priceCents\":79.00}", ProductSaveRequest.class));
        assertThrows(JsonProcessingException.class, () -> mapper.readValue(
                "{\"title\":\"鼠标\",\"priceCents\":\"7900\"}", ProductSaveRequest.class));
    }

    @Test
    void rejectsUnknownFieldsIncludingClientTime() {
        assertThrows(UnrecognizedPropertyException.class, () -> mapper.readValue(
                "{\"title\":\"鼠标\",\"priceCents\":7900,\"createdAt\":\"2026-12-31T00:00:00+08:00\"}",
                ProductSaveRequest.class));
    }
}
