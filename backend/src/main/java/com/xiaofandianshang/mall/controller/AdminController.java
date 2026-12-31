package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.AdminStatsResponse;
import com.xiaofandianshang.mall.dto.AdminUserResponse;
import com.xiaofandianshang.mall.dto.CategoryRequest;
import com.xiaofandianshang.mall.dto.OrderResponse;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.dto.RefundProcessRequest;
import com.xiaofandianshang.mall.dto.RefundResponse;
import com.xiaofandianshang.mall.dto.StatusRequest;
import com.xiaofandianshang.mall.entity.Category;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.AdminService;
import com.xiaofandianshang.mall.service.AuthRequestParser;
import com.xiaofandianshang.mall.service.CategoryService;
import com.xiaofandianshang.mall.service.OrderService;
import com.xiaofandianshang.mall.service.RefundService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;
    private final CategoryService categoryService;
    private final OrderService orderService;
    private final RefundService refundService;
    private final AuthRequestParser authRequestParser;

    @GetMapping("/stats")
    public AdminStatsResponse stats() {
        return adminService.stats();
    }

    @GetMapping("/users")
    public List<AdminUserResponse> listUsers() {
        return adminService.listUsers();
    }

    @PostMapping("/users/{id}/status")
    public AdminUserResponse updateUserStatus(@AuthenticationPrincipal UserPrincipal principal,
                                              @PathVariable Long id,
                                              HttpServletRequest request) {
        String status = authRequestParser.parseAdminUserStatus(request);
        return adminService.updateUserStatus(principal.getId(), id, status);
    }

    @GetMapping("/categories")
    public List<Category> listCategories() {
        return categoryService.list();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public Category createCategory(@RequestBody CategoryRequest request) {
        return categoryService.create(request);
    }

    @PutMapping("/categories/{id}")
    public Category updateCategory(@PathVariable Long id, @RequestBody CategoryRequest request) {
        return categoryService.update(id, request);
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCategory(@PathVariable Long id) {
        categoryService.delete(id);
    }

    @GetMapping("/products")
    public List<Product> listProducts(@RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) Integer status) {
        return adminService.listProducts(keyword, status);
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public Product createProduct(@RequestBody ProductSaveRequest request) {
        return adminService.createProduct(request);
    }

    @PutMapping("/products/{id}")
    public Product updateProduct(@PathVariable Long id, @RequestBody ProductSaveRequest request) {
        return adminService.updateProduct(id, request);
    }

    @PostMapping("/products/{id}/status")
    public Product updateProductStatus(@PathVariable Long id, @RequestBody StatusRequest request) {
        return adminService.updateProductStatus(id, request.status());
    }

    @GetMapping("/orders")
    public List<OrderResponse> listOrders(@RequestParam(required = false) String status) {
        return orderService.adminList(status);
    }

    @PostMapping("/orders/{orderNo}/ship")
    public OrderResponse shipOrder(@PathVariable String orderNo) {
        return orderService.shipOrder(orderNo);
    }

    @GetMapping("/refunds")
    public List<RefundResponse> listRefunds(@RequestParam(required = false) String status) {
        return refundService.listAll(status);
    }

    @PostMapping("/refunds/{refundNo}/approve")
    public RefundResponse approveRefund(@PathVariable String refundNo,
                                        @RequestBody(required = false) RefundProcessRequest request) {
        return refundService.approve(refundNo, request);
    }
}
