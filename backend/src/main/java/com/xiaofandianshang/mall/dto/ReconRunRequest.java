package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "手动触发对账请求（bizDate 选填，默认昨日）")
public record ReconRunRequest(
        @Schema(description = "业务日期 yyyy-MM-dd（≤ 昨日）", example = "2026-12-30")
        String bizDate
) {
}
