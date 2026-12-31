package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 审计日志分页列表响应：data = PageResponse&lt;AuditLogResponse&gt;。
 */
@JsonPropertyOrder({"code", "message", "data"})
@Schema(description = "审计日志分页列表响应封套")
public class AuditLogListResponse extends BaseResponse {

    @Schema(description = "分页审计日志数据")
    private final PageResponse<AuditLogResponse> data;

    public AuditLogListResponse(PageResponse<AuditLogResponse> data) {
        super();
        this.data = data;
    }

    public PageResponse<AuditLogResponse> getData() {
        return data;
    }
}
