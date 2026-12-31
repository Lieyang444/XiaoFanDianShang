package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.OrderCreateRequest;
import com.xiaofandianshang.mall.dto.OrderResponse;
import com.xiaofandianshang.mall.dto.PayRequest;
import com.xiaofandianshang.mall.dto.PayResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.OrderService;
import com.xiaofandianshang.mall.service.PaymentService;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
@Tag(name = "订单", description = "买家订单创建、查询、支付、取消与确认收货（需登录）")
public class OrderController {

    private final OrderService orderService;
    private final PaymentService paymentService;

    @GetMapping
    @Operation(summary = "我的订单列表", description = "可按订单状态筛选；返回备注、过期时间、异常标记、支付摘要与明细快照")
    public List<OrderResponse> list(@AuthenticationPrincipal UserPrincipal principal,
                                    @Parameter(description = "订单状态：PENDING_PAY/PAID/SHIPPED/COMPLETED/CANCELLED/REFUNDING/REFUNDED")
                                    @RequestParam(required = false) String status) {
        return orderService.list(principal.getId(), status);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建订单", description = "单笔订单仅含 1 个商品；校验商品在售与库存、可选备注（≤255 字符）、"
            + "按商品快照计算金额并原子扣减库存、同步绑定手机号；返回 expiresAt、remark 与明细快照")
    public OrderResponse create(@AuthenticationPrincipal UserPrincipal principal,
                                @RequestBody OrderCreateRequest request) {
        return orderService.create(principal.getId(), request);
    }

    @GetMapping("/{orderNo}")
    @Operation(summary = "订单详情", description = "买家本人订单，返回完整收货手机号、明细快照与 payment 支付摘要（可空）")
    public OrderResponse getByOrderNo(@AuthenticationPrincipal UserPrincipal principal,
                                      @Parameter(description = "订单号") @PathVariable String orderNo) {
        return orderService.getByOrderNo(principal.getId(), orderNo);
    }

    @PostMapping("/{orderNo}/pay")
    @Operation(summary = "发起支付", description = "仅本人未过期的 PENDING_PAY 可发起；请求体可选 {\"paymentMethod\":\"WECHAT\"}；"
            + "返回 { order, payParams }（真实模式订单保持 PENDING_PAY 待回调，dev mock 模式同步推进 PAID）；"
            + "订单过期返回 409 ORDER_EXPIRED 并惰性关单回补库存")
    public PayResponse pay(@AuthenticationPrincipal UserPrincipal principal,
                           @Parameter(description = "订单号") @PathVariable String orderNo,
                           @RequestBody(required = false) PayRequest request) {
        return paymentService.pay(principal.getId(), orderNo, request == null ? null : request.paymentMethod());
    }

    @PostMapping("/{orderNo}/cancel")
    @Operation(summary = "取消订单", description = "仅 PENDING_PAY 可取消，回补库存并写入系统库存留痕")
    public OrderResponse cancel(@AuthenticationPrincipal UserPrincipal principal,
                                @Parameter(description = "订单号") @PathVariable String orderNo) {
        return orderService.cancel(principal.getId(), orderNo);
    }

    @PostMapping("/{orderNo}/confirm")
    @Operation(summary = "确认收货", description = "仅 SHIPPED 可确认，订单进入 COMPLETED")
    public OrderResponse confirm(@AuthenticationPrincipal UserPrincipal principal,
                                 @Parameter(description = "订单号") @PathVariable String orderNo) {
        return orderService.confirmReceipt(principal.getId(), orderNo);
    }
}
