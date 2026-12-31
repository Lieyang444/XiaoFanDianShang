package com.xiaofandianshang.mall.service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

/**
 * 微信支付 APIv3 回调资源解密（AES-256-GCM）。
 */
public final class WechatPayCrypto {

    private static final int GCM_TAG_BITS = 128;

    private WechatPayCrypto() {
    }

    public static String decryptResource(String apiV3Key, String nonce, String associatedData, String ciphertextBase64) {
        if (apiV3Key == null || apiV3Key.isEmpty() || nonce == null || nonce.isEmpty()
                || ciphertextBase64 == null || ciphertextBase64.isEmpty()) {
            throw new IllegalArgumentException("解密参数不完整");
        }
        try {
            SecretKeySpec key = new SecretKeySpec(apiV3Key.getBytes(StandardCharsets.UTF_8), "AES");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, nonce.getBytes(StandardCharsets.UTF_8)));
            if (associatedData != null && !associatedData.isEmpty()) {
                cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            }
            byte[] plain = cipher.doFinal(Base64.getDecoder().decode(ciphertextBase64));
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("回调报文解密失败", ex);
        }
    }
}
