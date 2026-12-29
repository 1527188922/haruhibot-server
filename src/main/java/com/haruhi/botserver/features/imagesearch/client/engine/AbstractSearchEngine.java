package com.haruhi.botserver.features.imagesearch.client.engine;

import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.features.imagesearch.client.HttpData;
import com.haruhi.botserver.features.imagesearch.client.PicImageSearchException;
import com.haruhi.botserver.features.imagesearch.client.PicImageSearchUtil;
import com.haruhi.botserver.features.imagesearch.client.SearchInput;
import com.haruhi.botserver.features.imagesearch.client.SearchResponse;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;


@Slf4j
public abstract class AbstractSearchEngine<T extends AbstractSearchEngine<T>> implements SearchEngine {
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/99.0.4844.82 Safari/537.36";

    public static final int DEFAULT_TIMEOUT_MILLIS = 30_000;

    /**
     * 引擎接口地址
     * <p>
     * 不是 final：部分引擎（如saucenao）的地址来自配置文件，且支持热更新，
     * 需要在每次请求前重新读取最新值
     */
    protected String baseUrl;
    protected int timeoutMillis = DEFAULT_TIMEOUT_MILLIS;
    protected Map<String, String> headers = new LinkedHashMap<>();
    protected String cookies;

    protected AbstractSearchEngine(String baseUrl) {
        this(baseUrl, DEFAULT_TIMEOUT_MILLIS);
    }

    protected AbstractSearchEngine(String baseUrl, int timeoutMillis) {
        this.baseUrl = PicImageSearchUtil.stripTrailingSlash(baseUrl);
        this.headers.put("User-Agent", USER_AGENT);
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * 设置引擎接口地址，空值忽略
     */
    @SuppressWarnings("unchecked")
    public T baseUrl(String baseUrl) {
        if (StringUtils.isNotBlank(baseUrl)) {
            this.baseUrl = PicImageSearchUtil.stripTrailingSlash(baseUrl);
        }
        return (T) this;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    @SuppressWarnings("unchecked")
    public T timeoutMillis(int timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
        return (T) this;
    }

    public int getTimeoutMillis() {
        return timeoutMillis;
    }

    @SuppressWarnings("unchecked")
    public T header(String name, String value) {
        this.headers.put(name, value);
        return (T) this;
    }

    @SuppressWarnings("unchecked")
    public T cookies(String cookies) {
        this.cookies = cookies;
        return (T) this;
    }

    @Override
    public SearchResponse search(SearchInput input) {
        String inputDesc = describeInput(input);
        log.info("图片搜索开始 引擎:{} 输入:{}", type(), inputDesc);
        long start = System.currentTimeMillis();
        try {
            SearchResponse response = doSearch(input);
            DbLog.debug(BusinessModuleEnum.IMAGE_SEARCH, "图片搜索完成 引擎:{} 状态码:{} 结果数:{} 耗时:{}ms 输入:{}",
                    type(), response.getStatusCode(), response.getRaw().size(),
                    System.currentTimeMillis() - start, inputDesc);
            return response;
        } catch (RuntimeException e) {
            DbLog.error(BusinessModuleEnum.IMAGE_SEARCH, "图片搜索异常 引擎:{} 输入:{}", type(), inputDesc, e);
            throw e;
        }
    }

    protected abstract SearchResponse doSearch(SearchInput input);

    private String describeInput(SearchInput input) {
        if (input.hasUrl()) {
            return "url=" + input.url().orElse("");
        }
        if (input.hasFile()) {
            return "file=" + input.file().map(File::getAbsolutePath).orElse("");
        }
        if (input.hasBase64()) {
            return "base64(length=" + input.base64().map(String::length).orElse(0) + ")";
        }
        return "unknown";
    }

    protected HttpData get(String endpoint, Map<String, ?> params) {
        return request("GET", endpoint, params, null, null, null);
    }

    protected HttpData postForm(String endpoint, Map<String, ?> params, Map<String, ?> form, Map<String, ?> files) {
        return request("POST", endpoint, params, form, files, null);
    }

    protected HttpData postJson(String endpoint, Map<String, ?> params, Object json) {
        return request("POST", endpoint, params, null, null, JSONObject.toJSONString(json));
    }

    protected byte[] download(String url) {
        HttpRequest request = createRequestBuilder(url).GET().build();
        try {
            HttpResponse<byte[]> response = HttpClientUtil.sendByteArray(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new PicImageSearchException("download failed: " + response.statusCode());
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PicImageSearchException("download failed: interrupted", e);
        } catch (IOException e) {
            throw new PicImageSearchException("download failed: " + errorMessage(e), e);
        }
    }

    protected File downloadFile(String url, File file) {
        // 下载外部图片不携带引擎自身的 Origin/Referer/Cookie 等请求头，避免被图床拒绝，仅设置超时与浏览器 UA
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMillis))
                .header("User-Agent", USER_AGENT)
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = HttpClientUtil.sendInputStream(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new PicImageSearchException("download failed: " + response.statusCode());
            }
            try (InputStream in = response.body()) {
                FileUtil.writeToFile(in, file, -1, -1, null);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PicImageSearchException("download failed: interrupted", e);
        } catch (IOException e) {
            throw new PicImageSearchException("download failed: " + errorMessage(e), e);
        }
        return file;
    }

    protected String buildUrl(String url, Map<String, ?> params) {
        return HttpClientUtil.buildUrlWithQuery(url, PicImageSearchUtil.toObjectMap(params));
    }

    private HttpData request(String method, String endpoint, Map<String, ?> params, Map<String, ?> form,
                             Map<String, ?> files, String body) {
        String url = buildUrl(endpoint);
        if (params != null && !params.isEmpty()) {
            url = HttpClientUtil.buildUrlWithQuery(url, PicImageSearchUtil.toObjectMap(params));
        }
        HttpRequest.Builder builder = createRequestBuilder(url);
        if ("POST".equalsIgnoreCase(method)) {
            if (body != null) {
                builder.header("Content-Type", "application/json;charset=UTF-8")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            } else if (files != null && !files.isEmpty()) {
                HttpClientUtil.MultipartBody multipartBody = HttpClientUtil.multipartBody(form, files);
                builder.header("Content-Type", multipartBody.contentType())
                        .POST(multipartBody.publisher());
            } else {
                String formBody = buildFormBody(form);
                if (StringUtils.isNotEmpty(formBody)) {
                    builder.header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                            .POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8));
                } else {
                    builder.POST(HttpRequest.BodyPublishers.noBody());
                }
            }
        } else {
            builder.GET();
        }
        try {
            HttpResponse<InputStream> response = HttpClientUtil.sendInputStream(builder.build());
            try (InputStream in = HttpClientUtil.decodeBody(response.body(),
                    response.headers().firstValue("Content-Encoding").orElse(""))) {
                return new HttpData(new String(in.readAllBytes(), StandardCharsets.UTF_8),
                        response.statusCode(), url);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PicImageSearchException("request failed: interrupted", e);
        } catch (IOException e) {
            throw new PicImageSearchException("request failed: " + errorMessage(e), e);
        }
    }

    private HttpRequest.Builder createRequestBuilder(String url) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMillis));
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        if (StringUtils.isNotBlank(cookies)) {
            builder.header("cookie", cookies);
        }
        return builder;
    }

    private String buildFormBody(Map<String, ?> form) {
        if (form == null || form.isEmpty()) {
            return "";
        }
        return form.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getValue() != null)
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)
                        + "=" + URLEncoder.encode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private String errorMessage(IOException e) {
        return StringUtils.defaultIfBlank(e.getMessage(), e.getClass().getSimpleName());
    }

    protected String buildUrl(String endpoint) {
        if (StringUtils.isBlank(endpoint)) {
            return baseUrl;
        }
        if (endpoint.startsWith("http://") || endpoint.startsWith("https://")) {
            return endpoint;
        }
        return baseUrl + "/" + PicImageSearchUtil.trimSlash(endpoint);
    }
}
