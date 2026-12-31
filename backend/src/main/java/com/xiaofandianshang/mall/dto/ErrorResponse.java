package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * 统一错误响应：{ "error": { "code", "message", "fieldErrors"? } }。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(ErrorBody error) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorBody(String code, String message, Map<String, String> fieldErrors) {
    }

    public static ErrorResponse of(String code, String message) {
        return new ErrorResponse(new ErrorBody(code, message, null));
    }

    public static ErrorResponse of(String code, String message, Map<String, String> fieldErrors) {
        Map<String, String> fields = fieldErrors == null || fieldErrors.isEmpty() ? null : fieldErrors;
        return new ErrorResponse(new ErrorBody(code, message, fields));
    }
}
