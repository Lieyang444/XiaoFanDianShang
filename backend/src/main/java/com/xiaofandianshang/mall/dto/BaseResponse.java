package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 成功响应封套基类：{ "code": "OK", "message": "success", "data": ... }。
 * 响应 DTO 继承本类并追加 data，禁止直接返回 Entity。
 */
@JsonPropertyOrder({"code", "message", "data"})
@Schema(description = "成功响应封套：{ code, message, data }")
public class BaseResponse {

    public static final String OK_CODE = "OK";
    public static final String OK_MESSAGE = "success";

    private final String code;
    private final String message;

    protected BaseResponse() {
        this(OK_CODE, OK_MESSAGE);
    }

    protected BaseResponse(String code, String message) {
        this.code = code;
        this.message = message;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
