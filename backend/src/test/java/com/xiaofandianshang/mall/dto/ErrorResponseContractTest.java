package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ErrorResponseContractTest {

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());
    private static final Set<String> FORBIDDEN = Set.of(
            "password", "passwordhash", "passwordsalt", "salt", "verificationcode", "emailverificationcode");

    private JsonNode schema(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/auth/schemas/" + name)) {
            assertNotNull(in, "缺少 schema 文件: " + name);
            return JSON.readTree(in);
        }
    }

    private Set<String> names(JsonNode object) {
        List<String> list = new ArrayList<>();
        object.fieldNames().forEachRemaining(list::add);
        return new HashSet<>(list);
    }

    private void assertNoForbiddenKeys(JsonNode node) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String normalized = entry.getKey().toLowerCase().replace("_", "");
                assertFalse(FORBIDDEN.contains(normalized), "禁止字段: " + entry.getKey());
                assertNoForbiddenKeys(entry.getValue());
            }
        } else if (node.isArray()) {
            node.forEach(this::assertNoForbiddenKeys);
        }
    }

    @Test
    void userResponseMatchesSchemaExactly() throws Exception {
        UserResponse response = new UserResponse(1L, "alice", "爱丽丝", "alice@example.com",
                "USER", "active", LocalDateTime.of(2026, 1, 1, 0, 0), "/api/files/avatars/a.png", "139****5678");
        JsonNode json = JSON.valueToTree(response);
        JsonNode schema = schema("user.schema.json");

        assertEquals(names(schema.get("properties")), names(json));
        assertEquals(names(schema.get("properties")), new HashSet<>(List.of(
                "id", "username", "nickname", "email", "role", "status", "createdAt", "avatarUrl", "phone")));
        assertEquals(9, names(json).size());
        assertEquals(Set.of("active", "locked", "deleted", "email_unverified"),
                new HashSet<>(List.of(
                        schema.get("properties").get("status").get("enum").get(0).asText(),
                        schema.get("properties").get("status").get("enum").get(1).asText(),
                        schema.get("properties").get("status").get("enum").get(2).asText(),
                        schema.get("properties").get("status").get("enum").get(3).asText())));
        assertEquals(schema.get("additionalProperties").asBoolean(), false);
        assertNoForbiddenKeys(json);
    }

    @Test
    void authResponseMatchesSchemaExactly() throws Exception {
        AuthResponse response = new AuthResponse("token",
                new UserResponse(1L, "alice", "爱丽丝", null, "USER", "active", LocalDateTime.of(2026, 1, 1, 0, 0),
                        null, null));
        JsonNode json = JSON.valueToTree(response);
        JsonNode schema = schema("auth-response.schema.json");

        assertEquals(names(schema.get("properties")), names(json));
        assertEquals(Set.of("token", "user"), names(json));
        assertEquals("user.schema.json", schema.get("properties").get("user").get("$ref").asText());
        assertEquals(false, schema.get("additionalProperties").asBoolean());
        assertNoForbiddenKeys(json);
    }

    @Test
    void errorResponseMatchesSchemaExactly() throws Exception {
        ErrorResponse error = ErrorResponse.of("INVALID_REQUEST", "请求参数校验失败", Map.of("email", "邮箱格式不正确"));
        JsonNode json = JSON.valueToTree(error);
        JsonNode schema = schema("error.schema.json");

        assertEquals(Set.of("error"), names(json));
        assertEquals(names(schema.get("properties")), names(json));
        assertEquals(names(schema.get("properties").get("error").get("properties")), names(json.get("error")));
        assertEquals(Set.of("code", "message", "fieldErrors"), names(json.get("error")));
        assertEquals(false, schema.get("additionalProperties").asBoolean());
        assertEquals(false, schema.get("properties").get("error").get("additionalProperties").asBoolean());
        assertNoForbiddenKeys(json);
    }

    @Test
    void fieldErrorsKeysAreFieldIdentifiersAndExemptFromKeyScan() throws Exception {
        ErrorResponse error = ErrorResponse.of("INVALID_REQUEST", "请求参数校验失败",
                Map.of("password", "密码长度需为 6-64 位", "password_hash", "不支持的字段"));
        JsonNode json = JSON.valueToTree(error);

        assertEquals(Set.of("error"), names(json));
        assertEquals(Set.of("password", "password_hash"), names(json.get("error").get("fieldErrors")));
        assertFalse(json.get("error").get("fieldErrors").get("password_hash").asText().contains("bcrypt"));
        assertNoForbiddenKeys(json.get("error").get("code"));
        assertNoForbiddenKeys(json.get("error").get("message"));
    }

    @Test
    void schemaFilesContainNoForbiddenFieldNames() throws Exception {
        for (String name : List.of("user.schema.json", "auth-response.schema.json", "error.schema.json")) {
            assertNoForbiddenKeys(schema(name));
        }
    }
}
