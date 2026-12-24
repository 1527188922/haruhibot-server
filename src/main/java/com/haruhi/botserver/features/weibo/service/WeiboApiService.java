package com.haruhi.botserver.features.weibo.service;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.features.weibo.handler.WeiboParseHandler;
import com.haruhi.botserver.features.weibo.model.WeiboMedia;
import com.haruhi.botserver.features.weibo.model.WeiboMediaType;
import com.haruhi.botserver.features.weibo.model.WeiboParseException;
import com.haruhi.botserver.features.weibo.model.WeiboParseResult;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.StringUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;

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
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微博动态接口解析与媒体下载
 * <p>
 * 解析走网页版接口 {@code /ajax/statuses/show}，请求必须带有效身份的 cookie 与 x-xsrf-token，
 * 否则返回 {@code ok:-100}。未配置登录cookie，改为自动模拟新浪访客系统流程：
 * 访问微博页面拿 XSRF-TOKEN -> genvisitor拿tid -> incarnate换访客身份SUB/SUBP，
 * 把游客cookie缓存在内存；接口返回 ok:-100 时刷新一次cookie并重试。
 * <p>
 * 图片/视频 CDN 存在防盗链：浏览器 UA 且不带 {@code Referer: https://weibo.com/} 时直接返回 403，
 * 因此媒体统一由服务端带完整请求头下载到本地后再发送，不把微博原始媒体地址直接交给 QQ 拉取。
 */
@Service
@Slf4j
public class WeiboApiService {

    private static final String SHOW_URL = "https://weibo.com/ajax/statuses/show?id=%s&locale=zh-CN&isGetLongText=true";
    private static final String LONG_TEXT_URL = "https://weibo.com/ajax/statuses/longtext?id=%s";
    private static final String WEIBO_HOME_URL = "https://weibo.com/";
    private static final String VISITOR_PAGE_REFERER = "https://passport.weibo.com/visitor/visitor"
            + "?entry=miniblog&a=enter&url=https%3A%2F%2Fweibo.com%2F&domain=weibo.com";
    private static final String VISITOR_GEN_URL = "https://passport.weibo.com/visitor/genvisitor";
    private static final String VISITOR_INCARNATE_URL = "https://passport.weibo.com/visitor/visitor"
            + "?a=incarnate&t=%s&w=0&c=&gc=&cb=cross_domain&from=weibo&_rand=%s";
    /**
     * 访客系统设备指纹：旧版 genvisitor 只消费这5个字段，无需执行浏览器JS
     */
    private static final String VISITOR_FP = "{\"os\":\"1\",\"browser\":\"Edge159,0,0,0\","
            + "\"fonts\":\"undefined\",\"screenInfo\":\"1920*1080*24\",\"plugins\":\"\"}";
    private static final int VISITOR_SUCCESS_CODE = 20000000;
    private static final String REFERER = "https://weibo.com/";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36 Edg/159.0.0.0";
    private static final String ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8,en-GB;q=0.7,en-US;q=0.6";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration API_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofMinutes(20);
    private static final long MAX_MEDIA_BYTES = 300L * 1024 * 1024;
    private static final int BUFFER_SIZE = 8 * 1024;

    private static final Pattern XSRF_PATTERN = Pattern.compile("(?:^|;\\s*)XSRF-TOKEN=([^;]+)");

    /**
     * 图片尺寸键优先级：仅在接口未返回宽高时用于兜底比较
     */
    private static final List<String> IMAGE_SIZE_KEYS = List.of(
            "largest", "mw2000", "original", "large", "bmiddle", "thumbnail", "largecover");

    private static final Map<String, Integer> VIDEO_KEY_QUALITY = Map.ofEntries(
            Map.entry("mp4_720p_mp4", 60),
            Map.entry("mp4_hd_url", 50),
            Map.entry("stream_url_hd", 50),
            Map.entry("mp4_mp4_hd_url", 50),
            Map.entry("mp4_sd_url", 40),
            Map.entry("stream_url", 40),
            Map.entry("mp4_ld_mp4", 30)
    );

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * 获取 XSRF-TOKEN 时需要读取 302 响应头里的 Set-Cookie，不能自动跟随跳转
     */
    private static final HttpClient NO_REDIRECT_CLIENT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /**
     * 游客身份缓存：cookie 与 x-xsrf-token 一一对应
     */
    private volatile GuestSession guestSession;
    private final Object guestSessionLock = new Object();

    /**
     * 解析单条微博动态
     *
     * @param id         微博数字id或mblogid
     * @param refererUrl 消息中提取出的原始链接，作为请求 Referer
     */
    public WeiboParseResult fetch(String id, String refererUrl) {
        String referer = StringUtils.defaultIfBlank(refererUrl, REFERER);
        String showUrl = String.format(SHOW_URL, urlEncode(id));
        GuestSession session = getGuestSession();
        JSONObject status = requestJson(showUrl, referer, session);
        if (status.getIntValue("ok") == -100) {
            log.warn("微博游客cookie失效，刷新后重试 url:{}", refererUrl);
            session = refreshGuestSession(session);
            status = requestJson(showUrl, referer, session);
        }
        int ok = status.getIntValue("ok");
        if (ok != 1) {
            if (ok == -100) {
                throw new WeiboParseException("获取微博游客身份失败，请稍后重试");
            }
            throw new WeiboParseException("微博接口返回异常 ok:" + ok);
        }
        String text = buildText(status, referer, session);
        MediaCollector collector = new MediaCollector();
        collectStatusMedia(status, collector);
        JSONObject retweeted = status.getJSONObject("retweeted_status");
        if (retweeted != null) {
            collectStatusMedia(retweeted, collector);
        }
        List<WeiboMedia> medias = new ArrayList<>(collector.images());
        medias.addAll(collector.videos());
        return new WeiboParseResult(id, refererUrl, text, medias);
    }

    /**
     * 下载媒体到本地文件，失败或超过大小上限返回 false
     */
    public boolean downloadMedia(String url, Path target) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(DOWNLOAD_TIMEOUT)
                .header("user-agent", USER_AGENT)
                .header("referer", REFERER)
                .header("accept", "*/*")
                .header("accept-language", ACCEPT_LANGUAGE)
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                int statusCode = response.statusCode();
                if (statusCode < 200 || statusCode >= 300) {
                    log.warn("微博媒体下载失败 status:{} url:{}", statusCode, StringUtils.abbreviate(url, 120));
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
                    log.warn("微博媒体超过大小上限{}MB，已跳过 url:{}",
                            MAX_MEDIA_BYTES / 1024 / 1024, StringUtils.abbreviate(url, 120));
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
            deleteQuietly(target);
            return false;
        } catch (Exception e) {
            log.warn("微博媒体下载异常 url:{} error:{}", StringUtils.abbreviate(url, 120), e.getMessage());
            deleteQuietly(target);
            return false;
        }
    }

    // ==================================================================
    // 接口请求
    // ==================================================================

    private JSONObject requestJson(String url, String referer, GuestSession session) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(API_TIMEOUT)
                    .header("accept", "application/json, text/plain, */*")
                    .header("accept-language", ACCEPT_LANGUAGE)
                    .header("client-version", "v1.1.266")
                    .header("referer", referer)
                    .header("sec-ch-ua", "\"Microsoft Edge\";v=\"159\", \"Not/A)Brand\";v=\"8\", \"Chromium\";v=\"159\"")
                    .header("sec-ch-ua-mobile", "?0")
                    .header("sec-ch-ua-platform", "\"Windows\"")
                    .header("sec-fetch-dest", "empty")
                    .header("sec-fetch-mode", "cors")
                    .header("sec-fetch-site", "same-origin")
                    .header("user-agent", USER_AGENT)
                    .header("x-requested-with", "XMLHttpRequest")
                    .header("cookie", session.cookie())
                    .header("x-xsrf-token", session.xsrf())
                    .GET()
                    .build();
            HttpResponse<String> response = HTTP_CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new WeiboParseException("微博接口返回HTTP " + response.statusCode());
            }
            JSONObject json = JSONObject.parseObject(response.body());
            if (json == null) {
                throw new WeiboParseException("微博接口返回为空");
            }
            return json;
        } catch (WeiboParseException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WeiboParseException("请求微博接口被中断", e);
        } catch (Exception e) {
            throw new WeiboParseException("请求微博接口异常：" + e.getMessage(), e);
        }
    }

    // ==================================================================
    // 游客身份（新浪访客系统）
    // ==================================================================

    private GuestSession getGuestSession() {
        GuestSession session = this.guestSession;
        if (session != null) {
            return session;
        }
        synchronized (guestSessionLock) {
            if (this.guestSession == null) {
                this.guestSession = createGuestSession();
            }
            return this.guestSession;
        }
    }

    /**
     * 刷新游客身份；若并发场景下已有其他线程刷新过，直接复用新的缓存
     */
    private GuestSession refreshGuestSession(GuestSession failed) {
        synchronized (guestSessionLock) {
            if (this.guestSession != null && this.guestSession != failed) {
                return this.guestSession;
            }
            GuestSession session = createGuestSession();
            this.guestSession = session;
            return session;
        }
    }

    /**
     * 走一遍新浪访客系统：页面拿 XSRF-TOKEN -> genvisitor 拿 tid -> incarnate 换 sub/subp
     */
    private GuestSession createGuestSession() {
        try {
            String xsrf = fetchXsrfToken();
            String tid = fetchVisitorTid();
            GuestSession session = fetchVisitorIdentity(tid, xsrf);
            log.info("获取微博游客cookie成功 tid:{}", tid);
            return session;
        } catch (WeiboParseException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WeiboParseException("获取微博游客cookie被中断", e);
        } catch (Exception e) {
            throw new WeiboParseException("获取微博游客cookie异常：" + e.getMessage(), e);
        }
    }

    /**
     * 访问微博首页（不跟随302），从响应头 Set-Cookie 取 XSRF-TOKEN
     */
    private String fetchXsrfToken() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(WEIBO_HOME_URL))
                .timeout(API_TIMEOUT)
                .header("accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("accept-language", ACCEPT_LANGUAGE)
                .header("user-agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<Void> response = NO_REDIRECT_CLIENT.send(request, HttpResponse.BodyHandlers.discarding());
        for (String setCookie : response.headers().allValues("set-cookie")) {
            Matcher matcher = XSRF_PATTERN.matcher(setCookie);
            if (matcher.find()) {
                return matcher.group(1).trim();
            }
        }
        throw new WeiboParseException("获取微博XSRF-TOKEN失败 status:" + response.statusCode());
    }

    /**
     * 调用旧版 genvisitor 接口，用简化指纹换取访客 tid
     */
    private String fetchVisitorTid() throws Exception {
        String form = "cb=gen_callback&fp=" + URLEncoder.encode(VISITOR_FP, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(VISITOR_GEN_URL))
                .timeout(API_TIMEOUT)
                .header("accept", "*/*")
                .header("accept-language", ACCEPT_LANGUAGE)
                .header("content-type", "application/x-www-form-urlencoded; charset=UTF-8")
                .header("origin", "https://passport.weibo.com")
                .header("referer", VISITOR_PAGE_REFERER)
                .header("user-agent", USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = HTTP_CLIENT.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new WeiboParseException("请求访客genvisitor接口失败 HTTP " + response.statusCode());
        }
        JSONObject json = parseJsonp(response.body());
        if (json == null || json.getIntValue("retcode") != VISITOR_SUCCESS_CODE) {
            throw new WeiboParseException("访客genvisitor接口返回异常");
        }
        JSONObject data = json.getJSONObject("data");
        String tid = data == null ? null : StringUtils.trimToNull(data.getString("tid"));
        if (StringUtils.isBlank(tid)) {
            throw new WeiboParseException("访客genvisitor接口未返回tid");
        }
        return tid;
    }

    /**
     * 用 tid 换取访客身份 sub/subp，组装成可直接请求的游客cookie
     */
    private GuestSession fetchVisitorIdentity(String tid, String xsrf) throws Exception {
        String url = String.format(VISITOR_INCARNATE_URL, urlEncode(tid),
                ThreadLocalRandom.current().nextDouble());
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(API_TIMEOUT)
                .header("accept", "*/*")
                .header("accept-language", ACCEPT_LANGUAGE)
                .header("referer", VISITOR_PAGE_REFERER)
                .header("user-agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<String> response = HTTP_CLIENT.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new WeiboParseException("请求访客incarnate接口失败 HTTP " + response.statusCode());
        }
        JSONObject json = parseJsonp(response.body());
        if (json == null || json.getIntValue("retcode") != VISITOR_SUCCESS_CODE) {
            throw new WeiboParseException("访客incarnate接口返回异常");
        }
        JSONObject data = json.getJSONObject("data");
        String sub = data == null ? null : StringUtils.trimToNull(data.getString("sub"));
        String subp = data == null ? null : StringUtils.trimToNull(data.getString("subp"));
        if (StringUtils.isBlank(sub)) {
            throw new WeiboParseException("访客incarnate接口未返回sub");
        }
        StringBuilder cookie = new StringBuilder("SUB=").append(sub);
        if (StringUtils.isNotBlank(subp)) {
            cookie.append("; SUBP=").append(subp);
        }
        cookie.append("; XSRF-TOKEN=").append(xsrf);
        return new GuestSession(cookie.toString(), xsrf);
    }

    /**
     * 解析 JSONP 响应，取出花括号内的JSON对象
     */
    private JSONObject parseJsonp(String body) {
        if (StringUtils.isBlank(body)) {
            return null;
        }
        int start = body.indexOf('{');
        int end = body.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return JSONObject.parseObject(body.substring(start, end + 1));
        } catch (Exception e) {
            return null;
        }
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    // ==================================================================
    // 文本解析
    // ==================================================================

    private String buildText(JSONObject status, String referer, GuestSession session) {
        String author = screenName(status);
        String ownText = extractText(status, referer, session);
        StringBuilder sb = new StringBuilder();
        if (StringUtils.isNotBlank(author)) {
            sb.append("@").append(author);
        }
        if (StringUtils.isNotBlank(ownText)) {
            if (sb.length() > 0) {
                sb.append("\n");
            }
            sb.append(ownText);
        }
        JSONObject retweeted = status.getJSONObject("retweeted_status");
        if (retweeted != null) {
            String rtAuthor = screenName(retweeted);
            String rtText = extractText(retweeted, referer, session);
            if (StringUtils.isNotBlank(rtAuthor) || StringUtils.isNotBlank(rtText)) {
                if (sb.length() > 0) {
                    sb.append("\n\n");
                }
                sb.append("//@");
                if (StringUtils.isNotBlank(rtAuthor)) {
                    sb.append(rtAuthor);
                }
                if (StringUtils.isNotBlank(rtText)) {
                    sb.append("：").append(rtText);
                }
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private String screenName(JSONObject status) {
        JSONObject user = status.getJSONObject("user");
        return user == null ? null : StringUtils.trimToNull(user.getString("screen_name"));
    }

    private String extractText(JSONObject status, String referer, GuestSession session) {
        String text = StringUtil.stripInvisible(StringUtils.trimToNull(status.getString("text_raw")));
        if (StringUtils.isBlank(text)) {
            text = htmlToText(status.getString("text"));
        }
        if (Boolean.TRUE.equals(status.getBoolean("isLongText"))) {
            String longText = fetchLongText(status.getString("idstr"), referer, session);
            if (StringUtils.isNotBlank(longText)) {
                text = longText;
            }
        }
        return text;
    }

    private String fetchLongText(String id, String referer, GuestSession session) {
        if (StringUtils.isBlank(id)) {
            return null;
        }
        try {
            JSONObject json = requestJson(String.format(LONG_TEXT_URL, urlEncode(id)), referer, session);
            if (json.getIntValue("ok") != 1) {
                return null;
            }
            JSONObject data = json.getJSONObject("data");
            return data == null ? null : htmlToText(data.getString("longTextContent"));
        } catch (Exception e) {
            log.warn("获取微博长文失败 id:{} msg:{}", id, e.getMessage());
            return null;
        }
    }

    /**
     * 微博正文/长文HTML转纯文本：br转为换行，其余标签由jsoup剥离并解码实体
     */
    private String htmlToText(String html) {
        if (StringUtils.isBlank(html)) {
            return null;
        }
        String withBreaks = html.replaceAll("(?i)<br\\s*/?>", "\n");
        String text = Jsoup.parse(withBreaks).wholeText();
        return StringUtil.stripInvisible(text == null ? null : text.trim());
    }

    // ==================================================================
    // 媒体解析
    // ==================================================================

    private void collectStatusMedia(JSONObject status, MediaCollector collector) {
        collectImages(status, collector);
        JSONObject pageInfo = status.getJSONObject("page_info");
        if (pageInfo != null && ("video".equalsIgnoreCase(pageInfo.getString("type"))
                || pageInfo.getJSONObject("media_info") != null)) {
            collectVideo(pageInfo.getJSONObject("media_info"), pageInfo.getJSONObject("urls"), collector);
        }
        JSONObject mixMediaInfo = status.getJSONObject("mix_media_info");
        if (mixMediaInfo == null) {
            return;
        }
        JSONArray items = mixMediaInfo.getJSONArray("items");
        if (items == null) {
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            JSONObject item = items.getJSONObject(i);
            if (item == null) {
                continue;
            }
            JSONObject data = item.getJSONObject("data");
            if (data == null) {
                continue;
            }
            String type = item.getString("type");
            if ("pic".equalsIgnoreCase(type)) {
                JSONObject picInfo = data.getJSONObject("pic_info");
                collectImageInfo(picInfo == null ? data : picInfo, item.getString("id"), collector);
            } else if ("video".equalsIgnoreCase(type)) {
                JSONObject mediaInfo = data.getJSONObject("media_info");
                JSONObject urls = data.getJSONObject("urls");
                if (mediaInfo == null && urls == null) {
                    JSONObject dataPageInfo = data.getJSONObject("page_info");
                    if (dataPageInfo != null) {
                        mediaInfo = dataPageInfo.getJSONObject("media_info");
                        urls = dataPageInfo.getJSONObject("urls");
                    }
                }
                collectVideo(mediaInfo, urls, collector);
            }
        }
    }

    private void collectImages(JSONObject status, MediaCollector collector) {
        JSONObject picInfos = status.getJSONObject("pic_infos");
        Set<String> visited = new HashSet<>();
        if (picInfos != null) {
            JSONArray picIds = status.getJSONArray("pic_ids");
            if (picIds != null) {
                for (int i = 0; i < picIds.size(); i++) {
                    String picId = picIds.getString(i);
                    if (StringUtils.isNotBlank(picId) && visited.add(picId)) {
                        collectImageInfo(picInfos.getJSONObject(picId), picId, collector);
                    }
                }
            }
            for (String picId : picInfos.keySet()) {
                if (visited.add(picId)) {
                    collectImageInfo(picInfos.getJSONObject(picId), picId, collector);
                }
            }
        }
        if (!collector.hasImages()) {
            JSONArray pics = status.getJSONArray("pics");
            if (pics != null) {
                for (int i = 0; i < pics.size(); i++) {
                    String url = pics.getString(i);
                    if (StringUtils.isNotBlank(url)) {
                        collector.addImage(imageKey(null, url), url, imageUrlQuality(url));
                    }
                }
            }
        }
    }

    /**
     * 从单个 pic_info 中按分辨率面积选出画质最高的一张图
     */
    private void collectImageInfo(JSONObject picInfo, String fallbackId, MediaCollector collector) {
        if (picInfo == null) {
            return;
        }
        ImageCandidate best = null;
        for (String sizeKey : IMAGE_SIZE_KEYS) {
            best = pickImageCandidate(best, sizeKey, picInfo.getJSONObject(sizeKey));
        }
        for (Map.Entry<String, Object> entry : picInfo.entrySet()) {
            if (IMAGE_SIZE_KEYS.contains(entry.getKey()) || !(entry.getValue() instanceof JSONObject variant)) {
                continue;
            }
            best = pickImageCandidate(best, entry.getKey(), variant);
        }
        if (best == null) {
            return;
        }
        String picId = StringUtils.defaultIfBlank(picInfo.getString("pic_id"),
                StringUtils.defaultIfBlank(picInfo.getString("pid"), fallbackId));
        collector.addImage(imageKey(picId, best.url), best.url, best.quality);
    }

    private ImageCandidate pickImageCandidate(ImageCandidate current, String sizeKey, JSONObject variant) {
        if (variant == null) {
            return current;
        }
        String url = StringUtils.trimToNull(variant.getString("url"));
        if (url == null) {
            return current;
        }
        long quality = imageQuality(variant, sizeKey);
        if (current == null || quality > current.quality) {
            return new ImageCandidate(url, quality);
        }
        return current;
    }

    private long imageQuality(JSONObject variant, String sizeKey) {
        Integer width = variant.getInteger("width");
        Integer height = variant.getInteger("height");
        if (width != null && height != null && width > 0 && height > 0) {
            return (long) width * height;
        }
        int index = IMAGE_SIZE_KEYS.indexOf(sizeKey);
        return index < 0 ? 0 : IMAGE_SIZE_KEYS.size() - index;
    }

    private void collectVideo(JSONObject mediaInfo, JSONObject urls, MediaCollector collector) {
        VideoCandidate best = null;
        best = pickVideoCandidate(best, mediaInfo);
        best = pickVideoCandidate(best, urls);
        if (best == null) {
            return;
        }
        collector.addVideo(videoKey(best.url), best.url, best.quality);
    }

    private VideoCandidate pickVideoCandidate(VideoCandidate current, JSONObject urlsObj) {
        if (urlsObj == null) {
            return current;
        }
        for (Map.Entry<String, Object> entry : urlsObj.entrySet()) {
            if (!(entry.getValue() instanceof String rawUrl)) {
                continue;
            }
            String url = StringUtils.trimToNull(rawUrl);
            if (url == null || !url.startsWith("http") || !isVideoUrl(entry.getKey(), url)) {
                continue;
            }
            int quality = videoKeyQuality(entry.getKey());
            if (current == null || quality > current.quality) {
                current = new VideoCandidate(url, quality);
            }
        }
        return current;
    }

    private boolean isVideoUrl(String key, String url) {
        String lowerKey = StringUtils.defaultString(key).toLowerCase(Locale.ROOT);
        if (lowerKey.contains("h5") || lowerKey.contains("cover") || lowerKey.contains("pic")) {
            return false;
        }
        if (lowerKey.contains("mp4") || lowerKey.startsWith("stream_url")) {
            return true;
        }
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        return lowerUrl.contains(".mp4") || lowerUrl.contains("weibocdn.com");
    }

    private int videoKeyQuality(String key) {
        String lowerKey = StringUtils.defaultString(key).toLowerCase(Locale.ROOT);
        Integer quality = VIDEO_KEY_QUALITY.get(lowerKey);
        if (quality != null) {
            return quality;
        }
        if (lowerKey.contains("720")) {
            return 60;
        }
        if (lowerKey.contains("hd")) {
            return 50;
        }
        if (lowerKey.contains("sd")) {
            return 40;
        }
        if (lowerKey.contains("ld")) {
            return 30;
        }
        return 10;
    }

    /**
     * 同一图片在不同尺寸下共用同一个图片文件名/pic_id，以此作为去重键
     */
    private String imageKey(String picId, String url) {
        String fileName = urlFileName(url);
        if (StringUtils.isNotBlank(fileName)) {
            String baseName = FileUtil.getBaseName(fileName);
            if (StringUtils.isNotBlank(baseName)) {
                return baseName;
            }
        }
        return StringUtils.defaultIfBlank(picId, url);
    }

    private long imageUrlQuality(String url) {
        String lower = StringUtils.defaultString(url).toLowerCase(Locale.ROOT);
        if (lower.contains("/largest/")) {
            return 70;
        }
        if (lower.contains("/large/")) {
            return 65;
        }
        if (lower.contains("/mw2000/")) {
            return 60;
        }
        if (lower.contains("/orj1080/")) {
            return 55;
        }
        if (lower.contains("/orj960/") || lower.contains("/cmw960/")) {
            return 45;
        }
        if (lower.contains("/wap360/")) {
            return 30;
        }
        if (lower.contains("/wap180/")) {
            return 20;
        }
        return 10;
    }

    private String videoKey(String url) {
        try {
            URI uri = URI.create(url);
            String host = StringUtils.defaultString(uri.getHost()).toLowerCase(Locale.ROOT);
            String path = StringUtils.defaultString(uri.getPath());
            if (StringUtils.isNotBlank(path)) {
                return host + path;
            }
        } catch (Exception ignored) {
        }
        return url;
    }

    private static String urlFileName(String url) {
        if (StringUtils.isBlank(url)) {
            return null;
        }
        try {
            String path = StringUtils.defaultString(URI.create(url).getPath());
            int slash = path.lastIndexOf('/');
            String name = slash >= 0 ? path.substring(slash + 1) : path;
            return StringUtils.trimToNull(name);
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (Exception ignored) {
        }
    }

    /**
     * 媒体去重收集器：相同键只保留画质最高的一项，保持首次出现的顺序
     */
    private static final class MediaCollector {

        private final Map<String, WeiboMedia> images = new LinkedHashMap<>();
        private final Map<String, Long> imageQuality = new HashMap<>();
        private final Map<String, WeiboMedia> videos = new LinkedHashMap<>();
        private final Map<String, Integer> videoQuality = new HashMap<>();

        void addImage(String key, String url, long quality) {
            Long existing = imageQuality.get(key);
            if (existing != null && existing >= quality) {
                return;
            }
            imageQuality.put(key, quality);
            images.put(key, new WeiboMedia(WeiboMediaType.IMAGE, url, urlFileName(url)));
        }

        void addVideo(String key, String url, int quality) {
            Integer existing = videoQuality.get(key);
            if (existing != null && existing >= quality) {
                return;
            }
            videoQuality.put(key, quality);
            videos.put(key, new WeiboMedia(WeiboMediaType.VIDEO, url, urlFileName(url)));
        }

        boolean hasImages() {
            return !images.isEmpty();
        }

        List<WeiboMedia> images() {
            return new ArrayList<>(images.values());
        }

        List<WeiboMedia> videos() {
            return new ArrayList<>(videos.values());
        }
    }

    /**
     * 本地联调：解析一条微博动态
     */
    public static void main(String[] args) {
        String url = "https://weibo.com/7538150452/5379395269428656";
        Matcher matcher = WeiboParseHandler.WEIBO_LINK_PATTERN.matcher(url);
        if (!matcher.find()) {
            System.out.println("链接格式不匹配：" + url);
            return;
        }
        String id = matcher.group(1);
        System.out.println("解析链接：" + url);
        System.out.println("提取id：" + id);
        try {
            WeiboParseResult result = new WeiboApiService().fetch(id, url);
            System.out.println("博主/正文：");
            System.out.println(StringUtils.defaultIfBlank(result.text(), "<空>"));
            System.out.println("媒体数量：" + result.medias().size());
            for (WeiboMedia media : result.medias()) {
                System.out.println("  " + media.type() + " " + media.url() + " filename=" + media.filename());
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private record ImageCandidate(String url, long quality) {
    }

    private record VideoCandidate(String url, int quality) {
    }

    /**
     * 游客身份缓存：请求用 cookie 与对应的 x-xsrf-token
     */
    private record GuestSession(String cookie, String xsrf) {
    }
}
