package com.haruhi.botserver.shared.util;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
        return decodeBody(response.body(), response.headers().firstValue("Content-Encoding").orElse(""));
    }

    /**
     * 根据 Content-Encoding 包装响应体输入流，支持 gzip / deflate，其他情况原样返回
     */
    public static InputStream decodeBody(InputStream body, String contentEncoding) throws IOException {
        String encoding = contentEncoding == null ? "" : contentEncoding.trim();
        try {
            if ("gzip".equalsIgnoreCase(encoding)) {
                return new GZIPInputStream(body);
            }
            if ("deflate".equalsIgnoreCase(encoding)) {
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

    /**
     * multipart/form-data 请求体
     */
    public record MultipartBody(String contentType, HttpRequest.BodyPublisher publisher) {
    }

    private static final byte[] CRLF = "\r\n".getBytes(StandardCharsets.UTF_8);

    /**
     * 构造 multipart/form-data 请求体，支持普通表单字段与文件字段同时提交。
     * <p>
     * 文件内容按流式读取，不会整体加载到内存；Content-Length 通过各段长度预先计算。
     *
     * @param form  普通表单字段，可为 null
     * @param files 文件字段（值为 File），可为 null
     */
    public static MultipartBody multipartBody(Map<String, ?> form, Map<String, ?> files) {
        String boundary = "----HaruhiBotBoundary" + IdUtil.uuid();
        List<Object> segments = new ArrayList<>();
        if (form != null) {
            for (Map.Entry<String, ?> entry : form.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                segments.add(partHeader(boundary, entry.getKey(), null));
                segments.add(String.valueOf(entry.getValue()).getBytes(StandardCharsets.UTF_8));
                segments.add(CRLF);
            }
        }
        if (files != null) {
            for (Map.Entry<String, ?> entry : files.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                Object value = entry.getValue();
                if (value instanceof File file) {
                    segments.add(partHeader(boundary, entry.getKey(), file.getName()));
                    segments.add(file);
                } else {
                    segments.add(partHeader(boundary, entry.getKey(), null));
                    segments.add(String.valueOf(value).getBytes(StandardCharsets.UTF_8));
                }
                segments.add(CRLF);
            }
        }
        segments.add(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        long contentLength = 0;
        for (Object segment : segments) {
            if (segment instanceof byte[] bytes) {
                contentLength += bytes.length;
            } else if (segment instanceof File file) {
                contentLength += file.length();
            }
        }
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.ofInputStream(() -> new SegmentInputStream(segments));
        publisher = HttpRequest.BodyPublishers.fromPublisher(publisher, contentLength);
        return new MultipartBody("multipart/form-data; boundary=" + boundary, publisher);
    }

    /**
     * 按顺序读取 byte[] 与 File 段，文件按需打开、读完即关闭
     */
    private static final class SegmentInputStream extends InputStream {
        private final List<Object> segments;
        private int index;
        private InputStream current;

        private SegmentInputStream(List<Object> segments) {
            this.segments = segments;
        }

        @Override
        public int read() throws IOException {
            byte[] single = new byte[1];
            int read = read(single, 0, 1);
            return read == -1 ? -1 : single[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            while (true) {
                if (current == null) {
                    if (index >= segments.size()) {
                        return -1;
                    }
                    current = openSegment(segments.get(index++));
                }
                int read = current.read(b, off, len);
                if (read > 0) {
                    return read;
                }
                current.close();
                current = null;
            }
        }

        private InputStream openSegment(Object segment) throws IOException {
            if (segment instanceof byte[] bytes) {
                return new ByteArrayInputStream(bytes);
            }
            return Files.newInputStream(((File) segment).toPath());
        }

        @Override
        public void close() throws IOException {
            if (current != null) {
                try {
                    current.close();
                } finally {
                    current = null;
                }
            }
        }
    }

    private static byte[] partHeader(String boundary, String name, String filename) {
        StringBuilder sb = new StringBuilder();
        sb.append("--").append(boundary).append("\r\n");
        sb.append("Content-Disposition: form-data; name=\"").append(escapeHeaderParam(name)).append("\"");
        if (filename != null) {
            sb.append("; filename=\"").append(escapeHeaderParam(filename)).append("\"");
            sb.append("\r\nContent-Type: application/octet-stream");
        }
        sb.append("\r\n\r\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String escapeHeaderParam(String value) {
        return value.replace("\"", "\\\"").replace("\r", "").replace("\n", "");
    }
}
