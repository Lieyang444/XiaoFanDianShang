package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.OrderCreateRequest;
import com.xiaofandianshang.mall.dto.OrderResponse;
import com.xiaofandianshang.mall.dto.PayRequest;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @GetMapping
    public List<OrderResponse> list(@AuthenticationPrincipal UserPrincipal principal,
                                    @RequestParam(required = false) String status) {
        return orderService.list(principal.getId(), status);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse create(@AuthenticationPrincipal UserPrincipal principal,
                                @RequestBody OrderCreateRequest request) {
        return orderService.create(principal.getId(), request);
    }

    @GetMapping("/{orderNo}")
    public OrderResponse getByOrderNo(@AuthenticationPrincipal UserPrincipal principal,
                                      @PathVariable String orderNo) {
        return orderService.getByOrderNo(principal.getId(), orderNo);
    }

    @PostMapping("/{orderNo}/pay")
    public OrderResponse pay(@AuthenticationPrincipal UserPrincipal principal,
                             @PathVariable String orderNo,
                             @RequestBody(required = false) PayRequest request) {
        return orderService.pay(principal.getId(), orderNo, request == null ? null : request.paymentMethod());
    }

    @PostMapping("/{orderNo}/cancel")
    public OrderResponse cancel(@AuthenticationPrincipal UserPrincipal principal,
                                @PathVariable String orderNo) {
        return orderService.cancel(principal.getId(), orderNo);
    }

    @PostMapping("/{orderNo}/confirm")
    public OrderResponse confirm(@AuthenticationPrincipal UserPrincipal principal,
                                 @PathVariable String orderNo) {
        return orderService.confirmReceipt(principal.getId(), orderNo);
    }
}
