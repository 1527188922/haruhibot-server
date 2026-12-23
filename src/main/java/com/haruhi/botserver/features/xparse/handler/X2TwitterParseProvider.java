package com.haruhi.botserver.features.xparse.handler;

import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.features.xparse.model.TweetMedia;
import com.haruhi.botserver.features.xparse.model.TweetMediaType;
import com.haruhi.botserver.features.xparse.model.TweetParseException;
import com.haruhi.botserver.features.xparse.model.TweetParseResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * x2twitter.com 解析站点适配器
 * <p>
 * 解析：直接提交消息中提取出的原始推文链接，响应 data 是一段 HTML，
 * 文本取 h3；媒体从下载按钮（dl.snapcdn.app/get?token=JWT）提取，
 * 解码 JWT 拿到原始地址用于判定类型（视频/图片）与过滤视频封面缩略图，实际下载仍走按钮链接。
 * 下载：带站点要求的浏览器请求头，流式落盘并限制大小
 */
@Component
@Slf4j
public class X2TwitterParseProvider implements TweetParseProvider {

    private static final String SEARCH_URL = "https://x2twitter.com/api/ajaxSearch";
    private static final String SITE_ORIGIN = "https://x2twitter.com";
    private static final String SITE_REFERER = "https://x2twitter.com/zh-cn3";
    private static final String DOWNLOAD_REFERER = "https://x2twitter.com/";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36 Edg/159.0.0.0";
    private static final String DOWNLOAD_HOST = "dl.snapcdn.app";
    private static final String VIDEO_HOST = "video.twimg.com";
    private static final String IMAGE_HOST = "pbs.twimg.com";
    /**
     * 视频封面缩略图路径，不是推文内容，必须过滤
     */
    private static final String VIDEO_THUMB_PATH = "/tweet_video_thumb/";
    private static final int BUFFER_SIZE = 8 * 1024;

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Override
    public TweetParseSiteType type() {
        return TweetParseSiteType.X2TWITTER;
    }

    @Override
    public TweetParseResult parse(String tweetUrl) {
        String data = request(tweetUrl);
        Document document = Jsoup.parse(data);
        String text = extractText(document);
        List<TweetMedia> medias = extractMedias(document);
        return new TweetParseResult(tweetUrl, text, medias);
    }

    @Override
    public boolean download(String url, Path target) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(TIMEOUT)
                .header("user-agent", USER_AGENT)
                .header("referer", DOWNLOAD_REFERER)
                .header("accept", "*/*")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                int statusCode = response.statusCode();
                if (statusCode < 200 || statusCode >= 300) {
                    log.warn("x推文媒体下载失败 status:{} url:{}", statusCode, StringUtils.abbreviate(url, 100));
                    return false;
                }
                Files.createDirectories(target.getParent());
                long total = 0;
                boolean overflow = false;
                byte[] buffer = new byte[BUFFER_SIZE];
                try (OutputStream out = Files.newOutputStream(target,
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        total += read;
                        if (total > MAX_MEDIA_BYTES) {
                            overflow = true;
                            break;
                        }
                        out.write(buffer, 0, read);
                    }
                }
                if (overflow) {
                    log.warn("x推文媒体超过大小上限{}MB，已跳过 url:{}",
                            MAX_MEDIA_BYTES / 1024 / 1024, StringUtils.abbreviate(url, 100));
                    deleteQuietly(target);
                    return false;
                }
                if (total <= 0) {
                    deleteQuietly(target);
                    return false;
                }
                return true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("x推文媒体下载被中断");
            deleteQuietly(target);
            return false;
        } catch (Exception e) {
            log.warn("x推文媒体下载异常 url:{} error:{}", StringUtils.abbreviate(url, 100), e.getMessage());
            deleteQuietly(target);
            return false;
        }
    }

    private String request(String tweetUrl) {
        try {
            String form = "q=" + URLEncoder.encode(tweetUrl, StandardCharsets.UTF_8) + "&lang=zh-cn";
            HttpRequest request = HttpRequest.newBuilder(URI.create(SEARCH_URL))
                    .timeout(TIMEOUT)
                    .header("accept", "*/*")
                    .header("accept-language", "zh-CN,zh;q=0.9,en;q=0.8,en-GB;q=0.7,en-US;q=0.6")
                    .header("content-type", "application/x-www-form-urlencoded; charset=UTF-8")
                    .header("origin", SITE_ORIGIN)
                    .header("referer", SITE_REFERER)
                    .header("user-agent", USER_AGENT)
                    .header("x-requested-with", "XMLHttpRequest")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HTTP_CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new TweetParseException("解析站点返回HTTP " + response.statusCode());
            }
            JSONObject json = JSONObject.parseObject(response.body());
            if (json == null) {
                throw new TweetParseException("解析站点返回为空");
            }
            String status = json.getString("status");
            String data = json.getString("data");
            if (!"ok".equalsIgnoreCase(status) || StringUtils.isBlank(data)) {
                throw new TweetParseException("解析站点返回异常 status:" + status);
            }
            return data;
        } catch (TweetParseException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TweetParseException("请求解析站点被中断 url:" + tweetUrl, e);
        } catch (Exception e) {
            throw new TweetParseException("请求解析站点异常 url:" + tweetUrl + " " + e.getMessage(), e);
        }
    }

    /**
     * 推文文本：h3 节点文本（jsoup 自动解码 HTML 实体）
     */
    private String extractText(Document document) {
        Elements headings = document.select("h3");
        if (headings.isEmpty()) {
            return null;
        }
        String text = headings.stream()
                .map(Element::text)
                .map(String::trim)
                .filter(StringUtils::isNotBlank)
                .collect(Collectors.joining("\n"));
        return StringUtils.isBlank(text) ? null : text;
    }

    /**
     * 媒体列表：从下载按钮提取，解 JWT 判定类型并过滤封面缩略图；
     * 图片按原始地址去重，同一视频的不同画质地址只保留画质最高（分辨率面积最大）的一条
     */
    private List<TweetMedia> extractMedias(Document document) {
        Map<String, TweetMedia> mediaMap = new LinkedHashMap<>();
        Map<String, Integer> videoQualityMap = new HashMap<>();
        Elements links = document.select("a[href]");
        for (Element link : links) {
            String href = link.attr("href");
            if (StringUtils.isBlank(href) || !href.contains(DOWNLOAD_HOST)) {
                continue;
            }
            String token = extractToken(href);
            if (StringUtils.isBlank(token)) {
                continue;
            }
            JSONObject payload = decodeToken(token);
            if (payload == null) {
                continue;
            }
            String sourceUrl = payload.getString("url");
            String filename = payload.getString("filename");
            TweetMediaType type = resolveType(sourceUrl);
            if (type == null) {
                continue;
            }
            TweetMedia media = new TweetMedia(type, href, sourceUrl, filename);
            if (type == TweetMediaType.VIDEO) {
                VideoVariant variant = parseVideoVariant(URI.create(sourceUrl));
                if (variant != null) {
                    Integer existingQuality = videoQualityMap.get(variant.groupKey());
                    if (existingQuality != null && existingQuality >= variant.quality()) {
                        continue;
                    }
                    videoQualityMap.put(variant.groupKey(), variant.quality());
                    // LinkedHashMap 对已存在的 key 赋值不会改变迭代顺序，保序替换为更高画质
                    mediaMap.put(variant.groupKey(), media);
                    continue;
                }
            }
            // 非视频、或不满足多画质形态的地址，保持原有按原始地址去重逻辑
            mediaMap.putIfAbsent(sourceUrl, media);
        }
        return new ArrayList<>(mediaMap.values());
    }

    /**
     * 识别“同一视频多画质”地址：路径中含分辨率目录段（如 2038x2982）。
     * 分组键为 host + /vid/ 前缀（含媒体ID），屏蔽编码目录、分辨率与文件名的差异；
     * 若地址不含 /vid/ 则取分辨率段之前的目录部分作为分组键。
     * 不满足该形态的地址（如 /tweet_video/xxx.mp4）返回 null，回退原始地址去重逻辑
     */
    private VideoVariant parseVideoVariant(URI uri) {
        String path = StringUtils.defaultString(uri.getPath());
        String[] segments = path.split("/");
        int resolutionIndex = -1;
        int quality = 0;
        for (int i = 0; i < segments.length; i++) {
            int area = parseResolutionArea(segments[i]);
            if (area > 0) {
                resolutionIndex = i;
                quality = area;
                break;
            }
        }
        if (resolutionIndex < 0) {
            return null;
        }
        int vidIndex = path.indexOf("/vid/");
        String prefix = vidIndex >= 0
                ? path.substring(0, vidIndex + "/vid/".length())
                : String.join("/", Arrays.copyOfRange(segments, 0, resolutionIndex)) + "/";
        String groupKey = StringUtils.defaultString(uri.getHost()).toLowerCase(Locale.ROOT) + prefix;
        return new VideoVariant(groupKey, quality);
    }

    /**
     * 解析分辨率目录段（如 2038x2982），返回像素面积；非分辨率段返回 0
     */
    private int parseResolutionArea(String segment) {
        int x = segment.indexOf('x');
        if (x <= 0 || x == segment.length() - 1) {
            return 0;
        }
        try {
            int width = Integer.parseInt(segment.substring(0, x));
            int height = Integer.parseInt(segment.substring(x + 1));
            return width > 0 && height > 0 ? width * height : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private String extractToken(String href) {
        int index = href.indexOf("token=");
        if (index < 0) {
            return null;
        }
        String rest = href.substring(index + "token=".length());
        int end = rest.indexOf('&');
        return end >= 0 ? rest.substring(0, end) : rest;
    }

    /**
     * 仅 Base64URL 解码 JWT payload（不验签），取 url / filename
     */
    private JSONObject decodeToken(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length < 2) {
                return null;
            }
            byte[] decoded = Base64.getUrlDecoder().decode(parts[1]);
            return JSONObject.parseObject(new String(decoded, StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warn("解析下载token失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 根据 JWT 中解出的原始地址判定媒体类型；视频封面缩略图与未知地址返回 null 忽略
     */
    private TweetMediaType resolveType(String sourceUrl) {
        if (StringUtils.isBlank(sourceUrl)) {
            return null;
        }
        try {
            URI uri = URI.create(sourceUrl);
            String host = uri.getHost();
            String path = StringUtils.defaultString(uri.getPath());
            if (VIDEO_HOST.equalsIgnoreCase(host) && path.toLowerCase(Locale.ROOT).endsWith(".mp4")) {
                return TweetMediaType.VIDEO;
            }
            if (IMAGE_HOST.equalsIgnoreCase(host)) {
                return path.contains(VIDEO_THUMB_PATH) ? null : TweetMediaType.IMAGE;
            }
        } catch (Exception e) {
            log.warn("解析媒体地址失败: {}", sourceUrl);
        }
        return null;
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    /**
     * 多画质视频地址解析结果：分组键与画质分值（分辨率像素面积）
     */
    private record VideoVariant(String groupKey, int quality) {
    }
}
