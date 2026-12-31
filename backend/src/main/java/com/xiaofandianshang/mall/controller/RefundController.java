package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.RefundRequest;
import com.xiaofandianshang.mall.dto.RefundResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.RefundService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class RefundController {

    private final RefundService refundService;

    @PostMapping("/api/orders/{orderNo}/refunds")
    @ResponseStatus(HttpStatus.CREATED)
    public RefundResponse apply(@AuthenticationPrincipal UserPrincipal principal,
                                @PathVariable String orderNo,
                                @RequestBody RefundRequest request) {
        return refundService.apply(principal.getId(), orderNo, request);
    }

    @GetMapping("/api/refunds/mine")
    public List<RefundResponse> listMine(@AuthenticationPrincipal UserPrincipal principal) {
        return refundService.listMine(principal.getId());
    }
}
