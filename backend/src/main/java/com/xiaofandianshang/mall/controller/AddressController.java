package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.AddressRequest;
import com.xiaofandianshang.mall.entity.UserAddress;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.AddressService;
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
public class AddressController {

    private final AddressService addressService;

    @GetMapping
    public List<UserAddress> list(@AuthenticationPrincipal UserPrincipal principal) {
        return addressService.list(principal.getId());
    }

    @PostMapping
    public List<UserAddress> create(@AuthenticationPrincipal UserPrincipal principal,
                                    @RequestBody AddressRequest request) {
        return addressService.create(principal.getId(), request);
    }

    @PutMapping("/{id}")
    public List<UserAddress> update(@AuthenticationPrincipal UserPrincipal principal,
                                    @PathVariable Long id,
                                    @RequestBody AddressRequest request) {
        return addressService.update(principal.getId(), id, request);
    }

    @DeleteMapping("/{id}")
    public List<UserAddress> delete(@AuthenticationPrincipal UserPrincipal principal,
                                    @PathVariable Long id) {
        return addressService.delete(principal.getId(), id);
    }
}
