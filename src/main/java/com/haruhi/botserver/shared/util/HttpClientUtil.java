package com.haruhi.botserver.shared.util;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 全局共享的 JDK HttpClient。
 * <p>
 * HttpClient 线程安全，静态复用一份，避免每个类/每次请求重复创建连接池和 Selector 线程。
 */
public final class HttpClientUtil {

    /**
     * 通用浏览器 UA，供原本依赖 Hutool 默认 UA 的请求使用
     */
    public static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36";

    /**
     * 默认客户端：连接超时 10 秒，跟随常规重定向
     */
    public static final HttpClient DEFAULT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private HttpClientUtil() {
    }

    /**
     * 发送请求并按 UTF-8 读取响应体；中断时恢复线程中断标记
     */
    public static HttpResponse<String> sendString(HttpRequest request) throws IOException, InterruptedException {
        try {
            return DEFAULT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    /**
     * 按 application/x-www-form-urlencoded 规则拼接查询参数
     */
    public static String buildUrlWithQuery(String url, Map<String, ?> params) {
        if (params == null || params.isEmpty()) {
            return url;
        }
        String query = params.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
        return url + (url.contains("?") ? "&" : "?") + query;
    }

    private static String encode(Object value) {
        return URLEncoder.encode(String.valueOf(value), StandardCharsets.UTF_8);
    }
}
