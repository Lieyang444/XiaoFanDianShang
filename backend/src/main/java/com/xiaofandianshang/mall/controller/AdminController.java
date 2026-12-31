package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.AdminProductResponse;
import com.xiaofandianshang.mall.dto.AdminStatsResponse;
import com.xiaofandianshang.mall.dto.AdminUserResponse;
import com.xiaofandianshang.mall.dto.AuditLogListResponse;
import com.xiaofandianshang.mall.dto.CategoryRequest;
import com.xiaofandianshang.mall.dto.FunnelEventListResponse;
import com.xiaofandianshang.mall.dto.OrderListResponse;
import com.xiaofandianshang.mall.dto.OrderResponse;
import com.xiaofandianshang.mall.dto.PaymentResponse;
import com.xiaofandianshang.mall.dto.ProductImageUploadResponse;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.dto.ProductStatusRequest;
import com.xiaofandianshang.mall.dto.ReconDiffListResponse;
import com.xiaofandianshang.mall.dto.ReconDiffResponse;
import com.xiaofandianshang.mall.dto.ReconRunRequest;
import com.xiaofandianshang.mall.dto.ReconRunResponse;
import com.xiaofandianshang.mall.dto.RefundProcessRequest;
import com.xiaofandianshang.mall.dto.RefundRejectRequest;
import com.xiaofandianshang.mall.dto.RefundResponse;
import com.xiaofandianshang.mall.dto.ShipRequest;
import com.xiaofandianshang.mall.dto.StockAdjustRequest;
import com.xiaofandianshang.mall.dto.StockLogResponse;
import com.xiaofandianshang.mall.entity.Category;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.AdminService;
import com.xiaofandianshang.mall.service.AuditLogQueryService;
import com.xiaofandianshang.mall.service.AuthRequestParser;
import com.xiaofandianshang.mall.service.CategoryService;
import com.xiaofandianshang.mall.service.FunnelEventService;
import com.xiaofandianshang.mall.service.OrderService;
import com.xiaofandianshang.mall.service.PaymentReconService;
import com.xiaofandianshang.mall.service.PaymentService;
import com.xiaofandianshang.mall.service.ProductImageStorageService;
import com.xiaofandianshang.mall.service.RefundService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Tag(name = "运营后台", description = "运营管理员（ADMIN）使用的用户、分类、商品、订单、退款、观测与对账接口")
public class AdminController {

    private final AdminService adminService;
    private final CategoryService categoryService;
    private final OrderService orderService;
    private final PaymentService paymentService;
    private final RefundService refundService;
    private final AuthRequestParser authRequestParser;
    private final ProductImageStorageService productImageStorageService;
    private final FunnelEventService funnelEventService;
    private final PaymentReconService paymentReconService;
    private final AuditLogQueryService auditLogQueryService;

    @GetMapping("/stats")
    @Operation(summary = "数据概览", description = "返回用户数、商品数、订单数、待处理退款数、累计销售额（整数分），"
            + "新增当日/近 7 日经营指标（订单数、支付单数、支付 GMV、支付转化率、退款成功单数、退款率）与告警摘要")
    public AdminStatsResponse stats() {
        return adminService.stats();
    }

    @GetMapping("/users")
    @Operation(summary = "用户列表", description = "返回全部用户，手机号与头像等敏感信息按脱敏规则输出")
    public List<AdminUserResponse> listUsers() {
        return adminService.listUsers();
    }

    @PostMapping("/users/{id}/status")
    @Operation(summary = "锁定或解锁用户", description = "请求体为 {\"status\":\"active\"|\"locked\"}；deleted 为不可逆终态")
    public AdminUserResponse updateUserStatus(@AuthenticationPrincipal UserPrincipal principal,
                                              @Parameter(description = "用户 ID") @PathVariable Long id,
                                              HttpServletRequest request) {
        String status = authRequestParser.parseAdminUserStatus(request);
        return adminService.updateUserStatus(principal.getId(), id, status);
    }

    @GetMapping("/categories")
    @Operation(summary = "分类列表（运营）")
    public List<Category> listCategories() {
        return categoryService.list();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "新增分类")
    public Category createCategory(@RequestBody CategoryRequest request) {
        return categoryService.create(request);
    }

    @PutMapping("/categories/{id}")
    @Operation(summary = "更新分类")
    public Category updateCategory(@Parameter(description = "分类 ID") @PathVariable Long id,
                                   @RequestBody CategoryRequest request) {
        return categoryService.update(id, request);
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "删除分类")
    public void deleteCategory(@Parameter(description = "分类 ID") @PathVariable Long id) {
        categoryService.delete(id);
    }

    @GetMapping("/products")
    @Operation(summary = "商品列表（运营）", description = "返回全部状态商品，含 lowStock、stockAlert、sortWeight、createdBy、updatedAt 等运营字段")
    public List<AdminProductResponse> listProducts(
            @Parameter(description = "按标题或副标题模糊搜索") @RequestParam(required = false) String keyword,
            @Parameter(description = "状态筛选：draft / on / off") @RequestParam(required = false) String status) {
        return adminService.listProducts(keyword, status);
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "新增商品", description = "校验标题、价格（整数分且大于 0）、库存、主图/详情图 URL 与状态；初始库存大于 0 时写入库存留痕")
    public AdminProductResponse createProduct(@AuthenticationPrincipal UserPrincipal principal,
                                              @RequestBody ProductSaveRequest request) {
        return adminService.createProduct(principal.getId(), request);
    }

    @PutMapping("/products/{id}")
    @Operation(summary = "编辑商品", description = "禁止通过编辑接口修改 stock（显式传入返回 400）；状态变更需符合状态机；改价/状态实际变化写入审计日志")
    public AdminProductResponse updateProduct(@AuthenticationPrincipal UserPrincipal principal,
                                              @Parameter(description = "商品 ID") @PathVariable Long id,
                                              @RequestBody ProductSaveRequest request) {
        return adminService.updateProduct(principal.getId(), id, request);
    }

    @PostMapping("/products/{id}/status")
    @Operation(summary = "变更商品状态", description = "允许 draft→on/off、on→off、off→on，同状态幂等；非法迁移返回 409 INVALID_STATE_TRANSITION")
    public AdminProductResponse updateProductStatus(@AuthenticationPrincipal UserPrincipal principal,
                                                    @Parameter(description = "商品 ID") @PathVariable Long id,
                                                    @RequestBody ProductStatusRequest request) {
        return adminService.updateProductStatus(principal.getId(), id, request.status());
    }

    @DeleteMapping("/products/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "软删除商品", description = "等价于将 status 置为 off，不物理删除，可重新上架")
    public void deleteProduct(@AuthenticationPrincipal UserPrincipal principal,
                              @Parameter(description = "商品 ID") @PathVariable Long id) {
        adminService.deleteProduct(principal.getId(), id);
    }

    @PostMapping(value = "/products/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传商品图片", description = "multipart 字段 file；≤5MB，仅支持 JPEG/PNG/WebP 且校验文件魔数，返回站内相对 URL")
    public ProductImageUploadResponse uploadProductImage(
            @RequestPart(value = "file", required = false) MultipartFile file) {
        return new ProductImageUploadResponse(productImageStorageService.store(file));
    }

    @PostMapping("/products/{id}/stock")
    @Operation(summary = "调整库存", description = "请求体 { delta, reason }；delta 非 0 整数，调整后库存不得为负或超过上限，写入 stock_log 与审计日志")
    public AdminProductResponse adjustProductStock(@AuthenticationPrincipal UserPrincipal principal,
                                                   @Parameter(description = "商品 ID") @PathVariable Long id,
                                                   @RequestBody StockAdjustRequest request) {
        return adminService.adjustProductStock(principal.getId(), id, request);
    }

    @GetMapping("/products/{id}/stock-logs")
    @Operation(summary = "库存留痕列表", description = "按时间倒序返回该商品的库存变更记录（含运营手工调整与订单/退款系统动作）")
    public List<StockLogResponse> listProductStockLogs(@Parameter(description = "商品 ID") @PathVariable Long id) {
        return adminService.listProductStockLogs(id);
    }

    @GetMapping("/orders")
    @Operation(summary = "订单列表（运营）", description = "分页封套；status 缺省 PAID、ALL 查全部；page/size 默认 1/20、size 上限 50；"
            + "按 createdAt DESC, id DESC 排序；收货人手机号脱敏")
    public OrderListResponse listOrders(
            @Parameter(description = "订单状态：PENDING_PAY/PAID/SHIPPED/COMPLETED/CANCELLED/REFUNDING/REFUNDED 或 ALL；缺省 PAID")
            @RequestParam(required = false) String status,
            @Parameter(description = "是否异常订单：true 仅异常 / false 仅正常")
            @RequestParam(required = false) Boolean abnormal,
            @Parameter(description = "页码，默认 1") @RequestParam(required = false) Integer page,
            @Parameter(description = "每页条数，默认 20，上限 50") @RequestParam(required = false) Integer size) {
        return new OrderListResponse(orderService.adminPage(status, abnormal, page, size));
    }

    @GetMapping("/orders/{orderNo}")
    @Operation(summary = "订单详情（运营）", description = "返回单笔订单详情（含物流、支付摘要、明细快照、异常标记），手机号脱敏")
    public OrderResponse getOrder(@Parameter(description = "订单号") @PathVariable String orderNo) {
        return orderService.getAdminOrder(orderNo);
    }

    @GetMapping("/payments")
    @Operation(summary = "支付流水列表（运营）", description = "可按 orderNo、transactionId、status（SUCCESS/EXCEPTION/REFUNDED）筛选；"
            + "返回入账流水摘要，不返回 rawCallback 原始回调报文")
    public List<PaymentResponse> listPayments(
            @Parameter(description = "订单号精确匹配") @RequestParam(required = false) String orderNo,
            @Parameter(description = "微信支付交易号精确匹配") @RequestParam(required = false) String transactionId,
            @Parameter(description = "支付状态：SUCCESS / EXCEPTION / REFUNDED") @RequestParam(required = false) String status) {
        return paymentService.listAdmin(orderNo, transactionId, status);
    }

    @PostMapping("/orders/{orderNo}/ship")
    @Operation(summary = "订单发货", description = "请求体 {shippingCompany, shippingNo} 均必填去空白 1-64；仅 PAID 可发货并写物流字段；"
            + "相同物流重复提交幂等 200（不覆盖/不刷新 shippedAt/不重复审计），不同物流或非 PAID 返回 409 INVALID_STATE_TRANSITION")
    public OrderResponse shipOrder(@AuthenticationPrincipal UserPrincipal principal,
                                   @Parameter(description = "订单号") @PathVariable String orderNo,
                                   @RequestBody ShipRequest request) {
        return orderService.shipOrder(orderNo, request, principal.getId());
    }

    @GetMapping("/refunds")
    @Operation(summary = "退款单列表（运营）", description = "可按退款状态（PENDING/REFUNDING/REFUNDED/REJECTED/FAILED）与订单号精确筛选")
    public List<RefundResponse> listRefunds(
            @Parameter(description = "退款状态：PENDING / REFUNDING / REFUNDED / REJECTED / FAILED")
            @RequestParam(required = false) String status,
            @Parameter(description = "订单号精确筛选") @RequestParam(required = false) String orderNo) {
        return refundService.listAll(status, orderNo);
    }

    @PostMapping("/refunds/{refundNo}/approve")
    @Operation(summary = "同意退款", description = "仅 PENDING；阶段 A 事务进入 REFUNDING 并写审计，事务外调用微信退款（mock 同步成功）；"
            + "返回 200 RefundResponse，失败保持 REFUNDING + failReason/failCode，不返回 5xx")
    public RefundResponse approveRefund(@AuthenticationPrincipal UserPrincipal principal,
                                        @Parameter(description = "退款单号") @PathVariable String refundNo,
                                        @RequestBody(required = false) RefundProcessRequest request) {
        return refundService.approve(refundNo, principal.getId(), request);
    }

    @PostMapping("/refunds/{refundNo}/reject")
    @Operation(summary = "驳回退款", description = "请求体 {rejectReason} 必填 1-500；仅 PENDING；退款单 REJECTED 且订单回滚至申请前状态；写审计")
    public RefundResponse rejectRefund(@AuthenticationPrincipal UserPrincipal principal,
                                       @Parameter(description = "退款单号") @PathVariable String refundNo,
                                       @RequestBody RefundRejectRequest request) {
        return refundService.reject(refundNo, principal.getId(), request);
    }

    @PostMapping("/refunds/{refundNo}/retry")
    @Operation(summary = "重试退款", description = "仅 REFUNDING 且存在失败原因（或 FAILED）；先查询再以同一 out_refund_no 重提；返回 200 RefundResponse")
    public RefundResponse retryRefund(@AuthenticationPrincipal UserPrincipal principal,
                                      @Parameter(description = "退款单号") @PathVariable String refundNo) {
        return refundService.retry(refundNo, principal.getId());
    }

    @GetMapping("/funnel-events")
    @Operation(summary = "漏斗事件查询（运营）", description = "可按 userId/orderNo/eventType 筛选，按 created_at ASC, id ASC 分页返回")
    public FunnelEventListResponse listFunnelEvents(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String orderNo,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return new FunnelEventListResponse(
                funnelEventService.queryAdmin(userId, orderNo, eventType, page, size));
    }

    @PostMapping("/recon/run")
    @Operation(summary = "手动触发对账", description = "可选请求体 {bizDate}（默认昨日，≤昨日，非法 400 + fieldErrors.bizDate）；"
            + "只读资金表仅写 recon_diff；账单获取失败返回 502 RECON_BILL_FETCH_FAILED 且不生成差异")
    public ReconRunResponse runRecon(@RequestBody(required = false) ReconRunRequest request) {
        return paymentReconService.runManual(request == null ? null : request.bizDate());
    }

    @GetMapping("/recon/diffs")
    @Operation(summary = "对账差异列表（运营）", description = "可按 bizDate/status/diffType 筛选分页，返回分页封套")
    public ReconDiffListResponse listReconDiffs(
            @RequestParam(required = false) String bizDate,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String diffType,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return new ReconDiffListResponse(
                paymentReconService.listDiffs(bizDate, status, diffType, page, size));
    }

    @PostMapping("/recon/diffs/{id}/resolve")
    @Operation(summary = "标记对账差异已核对", description = "仅将 OPEN 置为 RESOLVED（幂等），不修改任何资金/业务数据")
    public ReconDiffResponse resolveReconDiff(@Parameter(description = "差异 ID") @PathVariable Long id) {
        return paymentReconService.resolve(id);
    }

    @GetMapping("/audit-logs")
    @Operation(summary = "审计日志查询（运营，只读）", description = "可按 action/targetType/targetId/operatorId/from/to 筛选分页，"
            + "按 created_at DESC, id DESC 排序；无修改/删除接口")
    public AuditLogListResponse listAuditLogs(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) Long targetId,
            @RequestParam(required = false) Long operatorId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return new AuditLogListResponse(
                auditLogQueryService.query(action, targetType, targetId, operatorId, from, to, page, size));
    }
}
