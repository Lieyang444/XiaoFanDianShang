package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.FunnelEventRequest;
import com.xiaofandianshang.mall.dto.FunnelEventResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.FunnelEventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/funnel-events")
@RequiredArgsConstructor
@Tag(name = "漏斗埋点", description = "买家客户端曝光/详情浏览事件上报（需登录 + 幂等键）")
public class FunnelEventController {

    private final FunnelEventService funnelEventService;

    @PostMapping
    @Operation(summary = "上报客户端漏斗事件", description = "仅允许 PRODUCT_EXPOSURE / PRODUCT_VIEW；eventId 全局唯一幂等：首次 201、重复 200")
    public ResponseEntity<FunnelEventResponse> report(@AuthenticationPrincipal UserPrincipal principal,
                                                      @RequestBody FunnelEventRequest request) {
        FunnelEventService.ReportResult result = funnelEventService.report(principal.getId(), request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.event());
    }
}
