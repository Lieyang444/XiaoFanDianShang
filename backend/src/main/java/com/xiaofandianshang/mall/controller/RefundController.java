package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.RefundRequest;
import com.xiaofandianshang.mall.dto.RefundResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.RefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Tag(name = "退款", description = "买家退款申请与查询（需登录）")
@RequiredArgsConstructor
public class RefundController {

    private final RefundService refundService;

    @PostMapping("/api/orders/{orderNo}/refunds")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "申请退款", description = "仅 PAID 或 SHIPPED 订单可申请；同一订单仅允许一笔退款")
    public RefundResponse apply(@AuthenticationPrincipal UserPrincipal principal,
                                @Parameter(description = "订单号") @PathVariable String orderNo,
                                @RequestBody RefundRequest request) {
        return refundService.apply(principal.getId(), orderNo, request);
    }

    @GetMapping("/api/refunds/mine")
    @Operation(summary = "我的退款记录", description = "返回本人全部退款历史（含驳回理由/失败原因/退款进度），支持可选 orderNo 精确筛选")
    public List<RefundResponse> listMine(@AuthenticationPrincipal UserPrincipal principal,
                                         @RequestParam(required = false) String orderNo) {
        return refundService.listMine(principal.getId(), orderNo);
    }
}
