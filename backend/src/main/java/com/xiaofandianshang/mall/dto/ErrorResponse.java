package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

/**
 * 统一错误响应：{ "error": { "code", "message", "fieldErrors"? } }。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "统一错误响应：{ error: { code, message, fieldErrors? } }")
public record ErrorResponse(
        @Schema(description = "错误详情")
        ErrorBody error) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "错误详情")
    public record ErrorBody(
            @Schema(description = "错误码，如 INVALID_REQUEST、UNAUTHENTICATED、FORBIDDEN、NOT_FOUND",
                    example = "INVALID_REQUEST")
            String code,
            @Schema(description = "人类可读的错误说明", example = "请求参数校验失败")
            String message,
            @Schema(description = "字段级校验错误，键为字段名、值为中文错误说明")
            Map<String, String> fieldErrors) {
    }

    public static ErrorResponse of(String code, String message) {
        return new ErrorResponse(new ErrorBody(code, message, null));
    }

    public static ErrorResponse of(String code, String message, Map<String, String> fieldErrors) {
        Map<String, String> fields = fieldErrors == null || fieldErrors.isEmpty() ? null : fieldErrors;
        return new ErrorResponse(new ErrorBody(code, message, fields));
    }
}
