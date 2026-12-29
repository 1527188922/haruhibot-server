package com.haruhi.botserver.shared.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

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

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    /**
     * 默认客户端：连接超时 10 秒，跟随常规重定向
     */
    public static final HttpClient DEFAULT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * 禁跳转客户端：需要读取 3xx 响应的 Location/Set-Cookie 时使用
     */
    public static final HttpClient NO_REDIRECT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private HttpClientUtil() {
    }

    /**
     * 发送请求；中断时恢复线程中断标记
     */
    public static <T> HttpResponse<T> send(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> bodyHandler)
            throws IOException, InterruptedException {
        try {
            return client.send(request, bodyHandler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    /**
     * 使用默认客户端发送请求并按 UTF-8 读取响应体
     */
    public static HttpResponse<String> sendString(HttpRequest request) throws IOException, InterruptedException {
        return send(DEFAULT, request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /**
     * 使用默认客户端发送请求并返回响应体输入流，调用方负责关闭流
     */
    public static HttpResponse<InputStream> sendInputStream(HttpRequest request) throws IOException, InterruptedException {
        return send(DEFAULT, request, HttpResponse.BodyHandlers.ofInputStream());
    }

    /**
     * 使用指定客户端发送请求并返回响应体输入流，调用方负责关闭流
     */
    public static HttpResponse<InputStream> sendInputStream(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        return send(client, request, HttpResponse.BodyHandlers.ofInputStream());
    }

    /**
     * 使用默认客户端发送请求，并根据响应头 Content-Encoding 返回解压后的响应体输入流，调用方负责关闭流
     */
    public static InputStream sendDecodedInputStream(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = sendInputStream(request);
        InputStream body = response.body();
        String contentEncoding = response.headers().firstValue("Content-Encoding").orElse("").trim();
        try {
            if ("gzip".equalsIgnoreCase(contentEncoding)) {
                return new GZIPInputStream(body);
            }
            if ("deflate".equalsIgnoreCase(contentEncoding)) {
                return inflate(body);
            }
            return body;
        } catch (IOException e) {
            body.close();
            throw e;
        }
    }

    /**
     * 解压deflate流，自动兼容zlib包装与不带zlib头的原始deflate
     */
    private static InputStream inflate(InputStream in) throws IOException {
        PushbackInputStream pbis = new PushbackInputStream(in, 2);
        byte[] header = pbis.readNBytes(2);
        pbis.unread(header, 0, header.length);
        boolean zlibWrapped = header.length == 2 && (header[0] & 0xFF) == 0x78
                && ((((header[0] & 0xFF) << 8) | (header[1] & 0xFF)) % 31 == 0);
        return new InflaterInputStream(pbis, new Inflater(!zlibWrapped));
    }

    /**
     * 使用默认客户端发送请求并将响应体一次性读入字节数组
     */
    public static HttpResponse<byte[]> sendByteArray(HttpRequest request) throws IOException, InterruptedException {
        return send(DEFAULT, request, HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * 使用指定客户端发送请求并将响应体一次性读入字节数组
     */
    public static HttpResponse<byte[]> sendByteArray(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        return send(client, request, HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * 使用指定客户端发送请求并丢弃响应体
     */
    public static HttpResponse<Void> sendDiscarding(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        return send(client, request, HttpResponse.BodyHandlers.discarding());
    }

    /**
     * 按 application/x-www-form-urlencoded 规则拼接查询参数
     */
    public static String buildUrlWithQuery(String url, Map<String, ?> params) {
        if (params == null || params.isEmpty()) {
            return url;
        }
        String query = params.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getValue() != null)
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
        if (query.isEmpty()) {
            return url;
        }
        return url + (url.contains("?") ? "&" : "?") + query;
    }

    private static String encode(Object value) {
        return URLEncoder.encode(String.valueOf(value), StandardCharsets.UTF_8);
    }
}
