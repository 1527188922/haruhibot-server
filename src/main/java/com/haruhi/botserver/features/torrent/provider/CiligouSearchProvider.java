package com.haruhi.botserver.features.torrent.provider;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.torrent.model.TorrentItem;
import com.haruhi.botserver.features.torrent.model.TorrentSearchResult;
import com.haruhi.botserver.features.torrent.model.TorrentSort;
import com.haruhi.botserver.shared.context.EventContext;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 磁力狗站点搜索提供者
 * <p>
 * 入口站点响应里会给出实际搜索站点地址；搜索前需要先获取cookie并通过人机验证
 */
@Slf4j
@Component
public class CiligouSearchProvider implements TorrentSearchProvider {

    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36 Edg/159.0.0.0";
    private static final String ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7";
    private static final String ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8,en-GB;q=0.7,en-US;q=0.6";
    private static final int TIMEOUT = 10 * 1000;
    private static final Duration REQUEST_TIMEOUT = Duration.ofMillis(TIMEOUT);

    /**
     * HttpClient 线程安全，静态复用一份，避免每次请求都新建连接池
     */
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(REQUEST_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final Pattern ATOB_PATTERN = Pattern.compile("atob\\(['\"]([^'\"]+)['\"]\\)");
    private static final Pattern LOCATION_PATTERN = Pattern.compile("location\\.href\\s*=\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern INFO_PATTERN = Pattern.compile("文件大小：\\s*(.*?)\\s*创建时间：\\s*(.*?)\\s*文件格式：\\s*(.*)$");
    private static final Pattern PAGE_PARAM_PATTERN = Pattern.compile("[?&]p=(\\d+)");

    private final Object cookieLock = new Object();
    private volatile String cachedBaseUrl;
    private volatile String cachedCookie;

    /**
     * 是否请求详情页获取磁力链接的内存开关，默认开启
     */
    private static volatile boolean fetchMagnetEnabled = true;

    public static boolean isFetchMagnetEnabled() {
        return fetchMagnetEnabled;
    }

    public static void setFetchMagnetEnabled(boolean enabled) {
        fetchMagnetEnabled = enabled;
    }

    @Override
    public String name() {
        return "磁力狗";
    }

    @Override
    public TorrentSort defaultSort() {
        return TorrentSort.RELEVANCE;
    }

    @Override
    public String mapSort(TorrentSort sort) {
        if (sort == null) {
            return null;
        }
        return switch (sort) {
            case TIME -> "time";
            case SIZE -> "length";
            case RELEVANCE -> "rele";
            case HOT -> "hits";
        };
    }

    @Override
    public TorrentSearchResult search(String keyword, TorrentSort sort, int page) {
        TorrentSearchResult searchResult = new TorrentSearchResult();
        searchResult.setProviderName(name());
        searchResult.setKeyword(keyword);
        searchResult.setSort(sort);
        try {
            String baseUrl = resolveBaseUrl();
            String body = requestSearch(baseUrl, keyword, sort, page);
            if (isVerificationPage(body)) {
                invalidateCookie();
                body = requestSearch(baseUrl, keyword, sort, page);
            }
            if (isVerificationPage(body)) {
                throw new IllegalStateException("站点人机验证未通过");
            }
            parseResponse(body, baseUrl, searchResult);
            if (fetchMagnetEnabled) {
                fillMagnetLinks(baseUrl, searchResult.getItems());
            }
        } catch (Exception e) {
            searchResult.setException(e);
        }
        return searchResult;
    }

    /**
     * 先请求入口站点，从响应脚本中解析出实际搜索站点地址，解析失败则使用配置的搜索站点地址兜底
     */
    private String resolveBaseUrl() {
        String entry = Configs.getStr(ConfigKey.URL_CONF_CILIGOU_ENTRY, null);
        if (StringUtils.isNotBlank(entry)) {
            try {
                HttpResponse<String> response = send(newRequestBuilder(stripTrailingSlash(entry)).GET().build());
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    String resolved = parseRedirectUrl(response.body());
                    if (StringUtils.isNotBlank(resolved)) {
                        return stripTrailingSlash(resolved);
                    }
                }
            } catch (Exception e) {
                log.warn("解析磁力狗入口地址异常，使用配置的搜索站点地址", e);
            }
        }
        String fallback = Configs.getStr(ConfigKey.URL_CONF_CILIGOU_SEARCH, null);
        if (StringUtils.isBlank(fallback)) {
            throw new IllegalStateException("未配置磁力狗搜索站点地址");
        }
        return stripTrailingSlash(fallback);
    }

    private static HttpRequest.Builder newRequestBuilder(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("accept", ACCEPT)
                .header("accept-language", ACCEPT_LANGUAGE)
                .header("user-agent", USER_AGENT);
    }

    private static HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        try {
            return HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    private String parseRedirectUrl(String body) {
        if (StringUtils.isBlank(body)) {
            return null;
        }
        String decoded = body;
        Matcher atob = ATOB_PATTERN.matcher(body);
        if (atob.find()) {
            try {
                String base64 = atob.group(1);
                byte[] bytes;
                try {
                    bytes = Base64.getDecoder().decode(base64);
                } catch (IllegalArgumentException e) {
                    bytes = Base64.getUrlDecoder().decode(base64);
                }
                String step = new String(bytes, StandardCharsets.UTF_8);
                decoded = URLDecoder.decode(step, StandardCharsets.UTF_8);
            } catch (Exception e) {
                log.warn("解码磁力狗入口响应异常", e);
                return null;
            }
        }
        Matcher location = LOCATION_PATTERN.matcher(decoded);
        if (location.find()) {
            return location.group(1);
        }
        return null;
    }

    private String requestSearch(String baseUrl, String keyword, TorrentSort sort, int page)
            throws IOException, InterruptedException {
        StringBuilder url = new StringBuilder(baseUrl)
                .append("/search?word=")
                .append(encodeKeyword(keyword));
        String sortParam = mapSort(sort);
        if (StringUtils.isNotBlank(sortParam)) {
            url.append("&sort=").append(sortParam);
        }
        url.append("&p=").append(page);
        String cookie = ensureCookie(baseUrl, false);
        HttpRequest.Builder builder = newRequestBuilder(url.toString())
                .header("referer", baseUrl + "/?from=bs5.org")
                .GET();
        if (StringUtils.isNotBlank(cookie)) {
            builder.header("cookie", cookie);
        }
        return send(builder.build()).body();
    }

    /**
     * 关键词按站点规则转换：UTF-8字节的URL安全Base64（去掉末尾等号）
     */
    private String encodeKeyword(String keyword) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(keyword.getBytes(StandardCharsets.UTF_8));
    }

    private boolean isVerificationPage(String body) {
        return StringUtils.isNotBlank(body)
                && (body.contains("Verification Page") || body.contains("challenge-c"));
    }

    private String ensureCookie(String baseUrl, boolean forceRefresh) {
        String cookie = cachedCookie;
        if (!forceRefresh && StringUtils.isNotBlank(cookie) && baseUrl.equals(cachedBaseUrl)) {
            return cookie;
        }
        synchronized (cookieLock) {
            if (!forceRefresh && StringUtils.isNotBlank(cachedCookie) && baseUrl.equals(cachedBaseUrl)) {
                return cachedCookie;
            }
            try {
                Map<String, String> cookies = new LinkedHashMap<>();
                String homeUrl = baseUrl + "/";
                HttpResponse<String> homeResp = send(newRequestBuilder(homeUrl).GET().build());
                collectCookies(homeResp, cookies);

                HttpRequest.Builder challengeBuilder = newRequestBuilder(homeUrl)
                        .header("content-type", "application/x-www-form-urlencoded")
                        .header("origin", baseUrl)
                        .header("referer", homeUrl);
                String cookieForChallenge = joinCookies(cookies);
                if (StringUtils.isNotBlank(cookieForChallenge)) {
                    challengeBuilder.header("cookie", cookieForChallenge);
                }
                HttpRequest challengeRequest = challengeBuilder
                        .POST(HttpRequest.BodyPublishers.ofString("act=challenge", StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> challengeResp = send(challengeRequest);
                collectCookies(challengeResp, cookies);
                String challengeBody = challengeResp.body();
                JSONObject json = null;
                try {
                    json = JSON.parseObject(challengeBody);
                } catch (Exception ignored) {
                }
                if (json == null || json.getIntValue("code") != 1) {
                    throw new IllegalStateException("人机验证失败：" + challengeBody);
                }
                String cookieHeader = joinCookies(cookies);
                if (StringUtils.isBlank(cookieHeader)) {
                    throw new IllegalStateException("站点未返回cookie");
                }
                cachedBaseUrl = baseUrl;
                cachedCookie = cookieHeader;
                return cookieHeader;
            } catch (Exception e) {
                throw new IllegalStateException("获取磁力狗站点cookie失败：" + e.getMessage(), e);
            }
        }
    }

    private void invalidateCookie() {
        cachedCookie = null;
        cachedBaseUrl = null;
    }

    private void collectCookies(HttpResponse<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.headers().allValues("Set-Cookie");
        if (CollectionUtils.isEmpty(setCookies)) {
            return;
        }
        for (String setCookie : setCookies) {
            if (StringUtils.isBlank(setCookie)) {
                continue;
            }
            String pair = setCookie.split(";", 2)[0].trim();
            int idx = pair.indexOf('=');
            if (idx <= 0) {
                continue;
            }
            cookies.put(pair.substring(0, idx).trim(), pair.substring(idx + 1).trim());
        }
    }

    private String joinCookies(Map<String, String> cookies) {
        return cookies.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("; "));
    }

    private void parseResponse(String response, String baseUrl, TorrentSearchResult searchResult) {
        if (StringUtils.isBlank(response)) {
            return;
        }
        Document document = Jsoup.parse(response);
        parseTotalPages(document, searchResult);
        Elements items = document.select("#Search_list_wrapper > li");
        if (CollectionUtils.isEmpty(items)) {
            return;
        }
        for (Element li : items) {
            try {
                Element titleLink = li.selectFirst("a.SearchListTitle_result_title");
                if (titleLink == null) {
                    continue;
                }
                TorrentItem item = new TorrentItem();
                item.setTitle(titleLink.text());
                String href = titleLink.attr("href");
                if (StringUtils.isNotBlank(href)) {
                    item.setDetailUrl(baseUrl + href);
                }
                StringBuilder description = new StringBuilder();
                Element info = li.selectFirst(".Search_list_info");
                if (info != null) {
                    Matcher matcher = INFO_PATTERN.matcher(info.text());
                    if (matcher.find()) {
                        description.append("文件大小：").append(matcher.group(1).trim())
                                .append("\n创建时间：").append(matcher.group(2).trim())
                                .append("\n文件格式：").append(matcher.group(3).trim());
                    } else {
                        description.append(info.text());
                    }
                }
                Element hot = li.selectFirst(".Search_result_type");
                if (hot != null && StringUtils.isNotBlank(hot.text())) {
                    if (!description.isEmpty()) {
                        description.append("\n");
                    }
                    description.append("热度：").append(hot.text().trim());
                }
                item.setDescription(description.toString());
                searchResult.getItems().add(item);
            } catch (Exception e) {
                log.error("解析磁力狗搜索结果异常", e);
            }
        }
    }

    /**
     * 并发请求每条结果的详情页获取磁力链接，获取成功后写入结果的磁力链接字段
     */
    private void fillMagnetLinks(String baseUrl, List<TorrentItem> items) {
        if (CollectionUtils.isEmpty(items)) {
            return;
        }
        String cookie;
        try {
            cookie = ensureCookie(baseUrl, false);
        } catch (Exception e) {
            log.warn("获取磁力狗详情页cookie失败，跳过磁力链接获取", e);
            return;
        }
        try (ExecutorService executor = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor())) {
            for (TorrentItem item : items) {
                String detailUrl = item.getDetailUrl();
                if (StringUtils.isBlank(detailUrl)) {
                    continue;
                }
                executor.submit(() -> fetchMagnet(detailUrl, baseUrl, cookie, item));
            }
        }
    }

    private void fetchMagnet(String detailUrl, String baseUrl, String cookie, TorrentItem item) {
        try {
            String body = requestDetail(detailUrl, baseUrl, cookie);
            if (StringUtils.isBlank(body)) {
                return;
            }
            Document document = Jsoup.parse(body);
            Element magnetLink = document.selectFirst("a.Information_magnet, a#down-url");
            if (magnetLink == null) {
                return;
            }
            String magnet = StringUtils.trimToNull(magnetLink.attr("href"));
            if (magnet != null && magnet.startsWith("magnet:")) {
                // detailUrl 保持详情页链接不变，磁力链接单独写入 magnetUrl
                item.setMagnetUrl(magnet);
            }
        } catch (Exception e) {
            log.warn("获取磁力狗磁力链接异常 detailUrl:{}", detailUrl, e);
        }
    }

    private String requestDetail(String detailUrl, String baseUrl, String cookie)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = newRequestBuilder(detailUrl)
                .header("referer", baseUrl + "/")
                .GET();
        if (StringUtils.isNotBlank(cookie)) {
            builder.header("cookie", cookie);
        }
        HttpResponse<String> response = send(builder.build());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return null;
        }
        return response.body();
    }

    /**
     * 从分页栏尾页链接的 p 参数解析总页数；分页栏存在但没有分页链接时只有 1 页
     */
    private void parseTotalPages(Document document, TorrentSearchResult searchResult) {
        Element pagination = document.selectFirst(".pagination");
        if (pagination == null) {
            return;
        }
        int totalPages = 1;
        for (Element link : pagination.select("a[href]")) {
            Matcher matcher = PAGE_PARAM_PATTERN.matcher(link.attr("href"));
            if (matcher.find()) {
                try {
                    totalPages = Math.max(totalPages, Integer.parseInt(matcher.group(1)));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        searchResult.setTotalPages(totalPages);
    }

    public static void main(String[] args) {
        CiligouSearchProvider provider = new CiligouSearchProvider();
        String keyword = "刀剑神域";
        TorrentSort sort = TorrentSort.TIME;
        int page = 2;
        TorrentSearchResult result = provider.search(keyword, sort, page);
        System.out.println("keyword=" + keyword + ", sort=" + sort + ", page=" + page);
        System.out.println("totalPages=" + result.getTotalPages());
        if (result.getException() != null) {
            System.out.println("exception=" + result.getException().getMessage());
        }
        System.out.println("items=" + result.getItems().size());
        result.getItems().forEach(item -> System.out.println(item));
    }

    private String stripTrailingSlash(String url) {
        return StringUtils.removeEnd(url, "/");
    }
}
