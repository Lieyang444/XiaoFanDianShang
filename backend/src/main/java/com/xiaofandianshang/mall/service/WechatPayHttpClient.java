package com.xiaofandianshang.mall.service;

/**
 * 微信支付 APIv3 HTTP 客户端抽象，便于单测替换。
 */
public interface WechatPayHttpClient {

    HttpResult post(String url, String authorization, String body);

    default HttpResult get(String url, String authorization) {
        throw new UnsupportedOperationException("GET 未实现");
    }

    default DownloadResult download(String url, String authorization) {
        throw new UnsupportedOperationException("下载未实现");
    }

    record HttpResult(int status, String body) {
    }

    record DownloadResult(int status, byte[] body, String hashType, String hashValue) {
    }
}
