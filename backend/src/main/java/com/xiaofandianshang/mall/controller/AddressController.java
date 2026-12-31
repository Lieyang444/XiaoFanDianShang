package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.AddressRequest;
import com.xiaofandianshang.mall.entity.UserAddress;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.AddressService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/addresses")
@RequiredArgsConstructor
@Tag(name = "地址", description = "买家收货地址管理（需登录）")
public class AddressController {

    private final AddressService addressService;

    @GetMapping
    @Operation(summary = "收货地址列表")
    public List<UserAddress> list(@AuthenticationPrincipal UserPrincipal principal) {
        return addressService.list(principal.getId());
    }

    @PostMapping
    @Operation(summary = "新增收货地址", description = "返回更新后的当前用户地址列表")
    public List<UserAddress> create(@AuthenticationPrincipal UserPrincipal principal,
                                    @RequestBody AddressRequest request) {
        return addressService.create(principal.getId(), request);
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新收货地址", description = "返回更新后的当前用户地址列表")
    public List<UserAddress> update(@AuthenticationPrincipal UserPrincipal principal,
                                    @Parameter(description = "地址 ID") @PathVariable Long id,
                                    @RequestBody AddressRequest request) {
        return addressService.update(principal.getId(), id, request);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除收货地址", description = "返回删除后的当前用户地址列表")
    public List<UserAddress> delete(@AuthenticationPrincipal UserPrincipal principal,
                                    @Parameter(description = "地址 ID") @PathVariable Long id) {
        return addressService.delete(principal.getId(), id);
    }
}
