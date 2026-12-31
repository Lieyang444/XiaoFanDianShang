package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.AddressRequest;
import com.xiaofandianshang.mall.entity.UserAddress;
import com.xiaofandianshang.mall.repository.UserAddressMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AddressService {

    private final UserAddressMapper addressMapper;

    public List<UserAddress> list(Long userId) {
        return addressMapper.findByUserId(userId);
    }

    @Transactional
    public List<UserAddress> create(Long userId, AddressRequest request) {
        ValidatedAddress v = validate(request);
        boolean makeDefault = Boolean.TRUE.equals(request.isDefault()) || addressMapper.countByUser(userId) == 0;
        if (makeDefault) {
            addressMapper.clearDefault(userId);
        }
        UserAddress address = UserAddress.builder()
                .userId(userId)
                .receiverName(v.receiverName())
                .phone(v.phone())
                .region(v.region())
                .detailAddress(v.detailAddress())
                .isDefault(makeDefault ? 1 : 0)
                .build();
        addressMapper.insert(address);
        return list(userId);
    }

    @Transactional
    public List<UserAddress> update(Long userId, Long id, AddressRequest request) {
        UserAddress existing = addressMapper.findByIdAndUser(id, userId);
        if (existing == null) {
            throw BusinessException.notFound("收货地址不存在");
        }
        ValidatedAddress v = validate(request);
        boolean makeDefault = Boolean.TRUE.equals(request.isDefault());
        if (makeDefault) {
            addressMapper.clearDefault(userId);
        }
        UserAddress updated = UserAddress.builder()
                .id(id)
                .userId(userId)
                .receiverName(v.receiverName())
                .phone(v.phone())
                .region(v.region())
                .detailAddress(v.detailAddress())
                .isDefault(makeDefault ? 1 : 0)
                .build();
        addressMapper.update(updated);
        return list(userId);
    }

    @Transactional
    public List<UserAddress> delete(Long userId, Long id) {
        UserAddress existing = addressMapper.findByIdAndUser(id, userId);
        if (existing == null) {
            throw BusinessException.notFound("收货地址不存在");
        }
        addressMapper.delete(id, userId);
        if (existing.getIsDefault() != null && existing.getIsDefault() == 1) {
            UserAddress latest = addressMapper.findLatestByUser(userId);
            if (latest != null) {
                addressMapper.markDefault(latest.getId(), userId);
            }
        }
        return list(userId);
    }

    private ValidatedAddress validate(AddressRequest request) {
        String receiverName = request.receiverName() == null ? "" : request.receiverName().trim();
        String phone = request.phone() == null ? "" : request.phone().trim();
        String region = request.region() == null ? "" : request.region().trim();
        String detailAddress = request.detailAddress() == null ? "" : request.detailAddress().trim();
        if (receiverName.isEmpty() || receiverName.length() > 32) {
            throw BusinessException.badRequest("收货人姓名长度需为 1-32 个字符");
        }
        if (!PhoneUtils.isValid(phone)) {
            throw BusinessException.badRequest("请输入正确的 11 位手机号");
        }
        phone = PhoneUtils.normalize(phone);
        if (region.isEmpty() || region.length() > 128) {
            throw BusinessException.badRequest("请填写所在地区");
        }
        if (detailAddress.isEmpty() || detailAddress.length() > 200) {
            throw BusinessException.badRequest("详细地址长度需为 1-200 个字符");
        }
        return new ValidatedAddress(receiverName, phone, region, detailAddress);
    }

    private record ValidatedAddress(String receiverName, String phone, String region, String detailAddress) {
    }
}
