package com.haruhi.botserver.features.jmcomic.service;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import cn.hutool.core.text.StrFormatter;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSONObject;
import com.luciad.imageio.webp.CompressionType;
import com.luciad.imageio.webp.WebPWriteParam;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.model.BaseResp;
import com.haruhi.botserver.features.jmcomic.client.model.Album;
import com.haruhi.botserver.features.jmcomic.client.model.Chapter;
import com.haruhi.botserver.features.jmcomic.client.model.DownloadParam;
import com.haruhi.botserver.features.jmcomic.client.model.SearchResp;
import com.haruhi.botserver.features.jmcomic.client.model.Series;
import com.haruhi.botserver.features.jmcomic.client.model.UserProfile;
import com.haruhi.botserver.features.jmcomic.model.JmAlbumOnlineSearchReq;
import com.haruhi.botserver.features.jmcomic.model.JmAlbumOnlineSearchResp;
import com.haruhi.botserver.features.jmcomic.model.JmApiLanguage;
import com.haruhi.botserver.features.jmcomic.model.JmOnlineSearchHistory;
import com.haruhi.botserver.features.jmcomic.model.JmSearchSortEnum;
import com.haruhi.botserver.features.jmcomic.model.JmTaskAction;
import com.haruhi.botserver.features.jmcomic.model.JmTaskInfo;
import com.haruhi.botserver.features.jmcomic.model.JmTaskSnapshot;
import com.haruhi.botserver.features.jmcomic.model.JmTaskStatusEnum;
import com.haruhi.botserver.features.jmcomic.util.JmFailMessages;
import com.haruhi.botserver.features.jmcomic.util.JmImageCipherUtil;
import com.haruhi.botserver.features.jmcomic.util.JmLineCatalog;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.shared.util.CollectionUtil;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.context.EventContext;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.RetryUtil;
import lombok.extern.slf4j.Slf4j;
import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.EncryptionMethod;
import org.apache.commons.codec.binary.Base64;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PageMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.*;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.spi.ImageReaderSpi;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.*;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@Slf4j
public class JmcomicService {

    /**
     * 默认接口线路（{@code jm.api_domain} 的默认值）。
     * <p>
     * 真源在 {@link JmLineCatalog}（线路清单，含测速用的候选线路），这里只是给老代码一个稳定的常量名。
     */
    public static final String DEFAULT_API_DOMAIN = JmLineCatalog.DEFAULT_API_HOST;
    private static final String APP_TOKEN_SECRET = "18comicAPP";
    private static final String APP_TOKEN_SECRET_2 = "18comicAPPContent";
    private static final String APP_DATA_SECRET = "185Hcomic3PAPP7R";
    private static final String APP_VERSION = "2.0.13";

    /** 默认图片线路（{@code jm.image_domain} 的默认值），真源同样是 {@link JmLineCatalog}。 */
    public static final String IMAGE_DOMAIN = JmLineCatalog.DEFAULT_IMAGE_HOST;
    public static final String COVER_DOMAIN = "cdn-msp3.18comic.vip";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36";

    private static final Duration API_REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration IMAGE_REQUEST_TIMEOUT = Duration.ofSeconds(10);

    /**
     * HttpClient 线程安全，静态复用一份，避免每次请求都新建连接池
     */
    private static final HttpClient API_HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final HttpClient IMAGE_HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public static final String JM_DEFAULT_PASSWORD = "1234";

    /** 密码模式：使用本子JM号的后三位数字作为密码（默认） */
    public static final String PASSWORD_MODE_JMID = "jmid";
    /** 密码模式：使用配置里的固定密码 */
    public static final String PASSWORD_MODE_FIXED = "fixed";

    /**
     * jmid 模式下密码取 JM 号的<b>后几位</b>。
     * <p>
     * 只取后三位是为了好手输：完整 JM 号有 6~7 位，手机上一个一个敲太累，
     * 后三位既能一眼从本子信息里对上，又足够区分。
     */
    private static final int JMID_PASSWORD_SUFFIX_LENGTH = 3;

    /**
     * 有损WebP质量，对应Android工程 ImageCodec.LOSSY_WEBP_QUALITY = 85
     * （实测与站点原始图/官方下载包体积同一量级，颜色几乎无差）
     */
    private static final float JM_WEBP_LOSSY_QUALITY = 0.85f;

    /**
     * 无损WebP质量，对应Android工程 ImageCodec.QUALITY_LOSSLESS = 100。
     * <p>
     * 无损模式下这个值只影响压缩努力程度（像素都不变），但默认的 0.75 与安卓不一致，所以显式对齐。
     */
    private static final float JM_WEBP_LOSSLESS_QUALITY = 1.0f;

    /**
     * PDF 内嵌 JPEG 质量，对应 Android 工程 ImageCodec.LOSSY_JPEG_QUALITY = 90。
     * 仅在 {@code jm.image.compress.enabled=true} 时使用；关闭时按无损内嵌。
     */
    private static final float JM_PDF_JPEG_QUALITY = 0.9f;

    /**
     * PDF 单页单边上限（200 英寸 @72dpi），对应 Android 工程 PdfPagePlan.MAX_PAGE_SIDE。
     * 超长图会按高度均匀切片，避免阅读器渲染异常。
     */
    private static final int PDF_MAX_PAGE_SIDE = 14400;

    /**
     * 一张图最多切几页（防御性上限，与 Android PdfPagePlan.MAX_SLICES 一致）。
     */
    private static final int PDF_MAX_SLICES = 64;

    /**
     * JM /search 接口每页固定返回80条
     */
    public static final int SEARCH_PAGE_SIZE = 80;
    private static final int DEFAULT_SEARCH_PAGE = 1;

    /**
     * JM接口网络超时重试的基础休眠时长（指数退避：1s、2s、4s...）
     */
    private static final long TIMEOUT_RETRY_SLEEP_MILLIS = 1000L;

    /**
     * 内存中的JM任务队列，同时承担"同一个JM不允许重复提交"的占位职责。
     * 只记录运行中和排队中的任务，不持久化，进程重启即清空。
     */
    private final JmTaskQueue taskQueue = new JmTaskQueue();


    @Autowired
    private JmcomicSqliteService jmcomicSqliteService;

    @Autowired
    private JmOnlineSearchHistoryStore jmOnlineSearchHistoryStore;

    public String getJmApiDomain(){
        String domain = JmLineCatalog.normalizeHost(Configs.getStr(ConfigKey.JM_API_DOMAIN, DEFAULT_API_DOMAIN));
        return StringUtils.isBlank(domain) ? DEFAULT_API_DOMAIN : domain;
    }

    /**
     * 图片域名（章节图片与封面 CDN），来自 {@code jm.image_domain}。
     * <p>
     * 留空/非法值时回落到默认线路，避免拼出 {@code https:///media/...} 这种不可用地址。
     */
    public static String getJmImageDomain() {
        String domain = JmLineCatalog.normalizeHost(Configs.getStr(ConfigKey.JM_IMAGE_DOMAIN, IMAGE_DOMAIN));
        return StringUtils.isBlank(domain) ? IMAGE_DOMAIN : domain;
    }

    /**
     * 执行一次GET并读取响应体。
     * <p>
     * 抽出来是为了让 /album、/search、/chapter 共用同一段超时重试逻辑：
     * 每次重试都重新建请求（不复用上一次已超时的连接），签名时间戳沿用第一次的，
     * 这样重试拿到的响应依然能用同一个ts解密。
     */
    private String executeGet(String url, HttpHeaders headerParam) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(API_REQUEST_TIMEOUT)
                .GET();
        applyHeaders(builder, headerParam);
        try {
            HttpResponse<String> response = API_HTTP_CLIENT.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    private static void applyHeaders(HttpRequest.Builder builder, HttpHeaders headers) {
        headers.forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
    }

    private static String encodeForm(Map<String, ?> params) {
        return params.entrySet().stream()
                .map(entry -> URLEncoder.encode(String.valueOf(entry.getKey()), StandardCharsets.UTF_8)
                        + "=" + URLEncoder.encode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    static String buildUrlWithQuery(String url, Map<String, ?> params) {
        if (params == null || params.isEmpty()) {
            return url;
        }
        return url + "?" + encodeForm(params);
    }

    /**
     * 按配置的最大重试次数执行一次JM接口请求。
     * <p>
     * 次数为0（默认）时不包装、直接执行一次；只有网络超时（连接超时/读超时/写超时）才重试，
     * 其它异常（响应为空、解密失败等）原样抛出，不做无意义的重试。
     *
     * @param maxRetry 最大重试次数，来自 jm.properties，0=不重试
     */
    private <T> T withTimeoutRetry(int maxRetry, Callable<T> action) throws Exception {
        if (maxRetry <= 0) {
            return action.call();
        }
        // RetryUtil 的 maxAttempt 是"总尝试次数"，所以是重试次数+1
        return RetryUtil.retry(maxRetry + 1, TIMEOUT_RETRY_SLEEP_MILLIS, true,
                JmcomicService::isNetworkTimeout, null, action);
    }

    /**
     * 异常链上是否存在网络超时。
     * JDK HttpClient 的连接/请求超时抛 HttpTimeoutException，读响应体时仍可能是 SocketTimeoutException
     */
    private static boolean isNetworkTimeout(Throwable throwable) {
        Throwable current = throwable;
        // 限制遍历深度，避免异常链异常时死循环
        for (int depth = 0; current != null && depth < 10; depth++) {
            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * 解析JM接口的JSON响应，非JSON（网关错误页、上游数据库故障提示等）统一折叠成简短提示。
     * <p>
     * 原文（可能是一整页HTML）只写日志，异常信息里只带 {@link JmFailMessages} 加工过的一句话，
     * 避免它被层层拼接到QQ消息/管理端提示里。
     *
     * @param body    响应原文
     * @param apiName 接口名，仅用于日志
     * @return 解析后的JSON
     */
    private static JSONObject parseJmBody(String body, String apiName) {
        String abnormal = JmFailMessages.abnormalBody(body);
        if (abnormal != null) {
            log.error("JM {}接口返回异常内容 body:{}", apiName, body);
            throw new IllegalStateException(abnormal);
        }
        try {
            return JSONObject.parseObject(body);
        } catch (Exception e) {
            log.error(StrFormatter.format("JM {}接口响应解析异常 body:{}", apiName, body), e);
            throw new IllegalStateException(JmFailMessages.parseFail(body), e);
        }
    }

    /**
     * 取响应里的加密data字段并校验，为空时给出简短提示
     */
    private static String requireData(JSONObject jsonObject, String apiName) {
        String encryptedData = jsonObject.getString("data");
        if (StringUtils.isBlank(encryptedData)) {
            log.error("JM {}接口响应 data字段为空", apiName);
            throw new IllegalStateException("JM服务器返回数据为空，请稍后重试");
        }
        return encryptedData;
    }


    public UserProfile login(String username, String password) throws Exception {
        return login(username, password, JmApiLanguage.DEFAULT);
    }

    /**
     * 登录(可指定接口语言)
     * <p>
     * 官方App的 fetchGet 只给GET接口自动补 {@code lang}；这里为了让「所有JM接口都能指定语言」
     * 保持一致，POST表单里也带上 {@code lang}。语言只影响服务端渲染的中文文案，登录结果本身与它无关。
     *
     * @param language 接口语言，null=简体中文
     */
    public UserProfile login(String username, String password, JmApiLanguage language) throws Exception {
        String url = "https://" + this.getJmApiDomain() + "/login";


        long ts = System.currentTimeMillis() / 1000;
        HttpHeaders headerParam = headerParam(ts);

        HashMap<String, Object> formData = new HashMap<>();
        formData.put("username", username);
        formData.put("password", password);
        formData.put("lang", languageOrDefault(language).getCode());
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(API_REQUEST_TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(encodeForm(formData), StandardCharsets.UTF_8));
        applyHeaders(builder, headerParam);
        HttpResponse<String> httpResponse = API_HTTP_CLIENT.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JSONObject jsonObject = parseJmBody(httpResponse.body(), "/login");
        String data = decryptData(ts, requireData(jsonObject, "/login"));
        return JSONObject.parseObject(data, UserProfile.class);
    }

    /**
     * 当前密码模式，非法值一律按 jmid 处理（不写错配置就不会踩坑）
     */
    private String passwordMode() {
        String mode = Configs.getStr(ConfigKey.JM_PASSWORD_MODE, PASSWORD_MODE_JMID);
        return PASSWORD_MODE_FIXED.equalsIgnoreCase(StringUtils.trimToEmpty(mode)) ? PASSWORD_MODE_FIXED : PASSWORD_MODE_JMID;
    }

    /**
     * 本子归档文件（zip 与 pdf <b>共用</b>）的密码。
     * <p>
     * 来源由 {@code jm.password.mode} 决定：
     * <ul>
     *     <li>{@code jmid}（默认）：用本子 JM 号的后三位数字（不足三位则整个 JM 号），
     *         下载后直接输这几位数字即可打开；</li>
     *     <li>{@code fixed}：用 {@code jm.password.fixed}，留空则回落到 {@link #JM_DEFAULT_PASSWORD}。</li>
     * </ul>
     * 密码只影响之后新生成的 zip/pdf：已加密的文件没法改写密码，只能重新生成。
     *
     * @param albumId 本子 JM 号；null 时回落到 {@link #JM_DEFAULT_PASSWORD}
     */
    public String resolveArchivePassword(Long albumId) {
        return resolveArchivePassword(albumId, passwordMode(), Configs.getStr(ConfigKey.JM_PASSWORD_FIXED, null));
    }

    /**
     * 密码计算本体（纯函数，便于单测）
     *
     * @param mode          密码模式，只有 {@link #PASSWORD_MODE_FIXED} 会走固定密码，其余一律按 jmid
     * @param fixedPassword 固定密码，空白时回落到 {@link #JM_DEFAULT_PASSWORD}
     */
    static String resolveArchivePassword(Long albumId, String mode, String fixedPassword) {
        if (PASSWORD_MODE_FIXED.equalsIgnoreCase(StringUtils.trimToEmpty(mode))) {
            String fixed = StringUtils.trimToEmpty(fixedPassword);
            return fixed.isEmpty() ? JM_DEFAULT_PASSWORD : fixed;
        }
        return albumId == null ? JM_DEFAULT_PASSWORD : jmidPassword(albumId);
    }

    /**
     * jmid 模式的密码：JM 号的<b>后三位数字</b>；不足三位时整个 JM 号就是密码。
     * <p>
     * 例：{@code 480854 -> "854"}、{@code 12 -> "12"}、{@code 345 -> "345"}。
     */
    static String jmidPassword(Long albumId) {
        String jmId = String.valueOf(albumId);
        if (jmId.length() <= JMID_PASSWORD_SUFFIX_LENGTH) {
            return jmId;
        }
        return jmId.substring(jmId.length() - JMID_PASSWORD_SUFFIX_LENGTH);
    }

    /**
     * 密码的展示文案（下发到 QQ / 管理端消息里）。
     * <p>
     * jmid 模式下额外标注来源，避免用户看到一串数字不知道是什么；
     * fixed 模式只给密码本身。
     */
    public String describeArchivePassword(Long albumId) {
        String password = resolveArchivePassword(albumId);
        if (!PASSWORD_MODE_JMID.equals(passwordMode())) {
            return password;
        }
        boolean suffixMode = albumId != null && String.valueOf(albumId).length() > JMID_PASSWORD_SUFFIX_LENGTH;
        return password + (suffixMode ? "（密码是JM号后三位）" : "（密码就是JM号）");
    }

    public int getThreads(){
        int thread = Configs.getInt(ConfigKey.JM_DOWNLOAD_THREADS, Runtime.getRuntime().availableProcessors());
        if(thread <= 0){
            return Runtime.getRuntime().availableProcessors();
        }
        return thread;
    }

    protected boolean isJmOperationParallel(){
        return Configs.getBool(ConfigKey.JM_OPERATION_PARALLEL_ENABLED, false);
    }

    /**
     * 该JM被任务占用（执行中或排队等待）时返回占用者的动作文案，未被占用返回null
     */
    public String getJmOccupiedAction(String aid) {
        return taskQueue.occupiedAction(aid);
    }

    <T> BaseResp<T> executeWithJmLock(String aid, String actionName, JmOperation<T> operation) {
        return executeWithJmLock(aid, actionName, operation, null);
    }

    /**
     * 兼容历史动作文案入口
     */
    <T> BaseResp<T> executeWithJmLock(String aid, String actionName, JmOperation<T> operation, Consumer<BaseResp<T>> onComplete) {
        return executeWithJmLock(aid, JmTaskAction.fromActionName(actionName), operation, onComplete, null);
    }

    <T> BaseResp<T> executeWithJmLock(String aid, JmTaskAction action, JmOperation<T> operation) {
        return executeWithJmLock(aid, action, operation, null, null);
    }

    <T> BaseResp<T> executeWithJmLock(String aid, JmTaskAction action, String albumName, JmOperation<T> operation) {
        return executeWithJmLock(aid, action, operation, null, albumName);
    }

    /**
     * 统一的JM任务入口
     * <p>
     * 同一个JM同时只允许一个任务(运行中和排队中都算占用)。
     * 串行模式：任务先入队，由队列工作线程按提交顺序执行，调用方立即得到"已加入队列"。
     * 并行模式：在当前线程直接执行，调用方拿到的就是执行结果(保持原有行为)。
     * <p>
     * 任务状态只存在内存中，仅用于管理端展示以及取消排队中的任务。
     */
    <T> BaseResp<T> executeWithJmLock(String aid, JmTaskAction action, JmOperation<T> operation,
                                     Consumer<BaseResp<T>> onComplete, String albumName) {
        boolean parallel = isJmOperationParallel();
        String actionName = action.getActionName();
        String occupied = taskQueue.tryAcquire(aid, actionName);
        if (occupied != null) {
            BaseResp<T> rejected = BaseResp.fail("此JM" + aid + "正在执行或排队等待"
                    + StringUtils.defaultIfBlank(occupied, "操作") + "，请勿重复提交");
            notifyResult(onComplete, rejected);
            return rejected;
        }
        TaskBodyImpl<T> body = new TaskBodyImpl<>(aid, actionName, operation, onComplete);
        String coverUrl = buildTaskCoverUrl(aid);
        if (parallel) {
            taskQueue.runNow(aid, action, albumName, coverUrl, body);
            BaseResp<T> result = body.getResult();
            // 极端情况下(任务体抛出Error)拿不到结果，兜底返回失败而不是null
            return result == null ? BaseResp.fail(actionName + "执行异常") : result;
        }
        taskQueue.enqueue(aid, action, albumName, coverUrl, body);
        return BaseResp.queued(StrFormatter.format("【{}】已加入队列，等待执行", actionName));
    }

    /**
     * 执行任务操作，异常统一转成失败响应
     */
    private <T> BaseResp<T> doExecute(String aid, String actionName, JmOperation<T> operation) {
        try {
            return operation.execute();
        } catch (Exception e) {
            log.error("JM漫画操作异常 aid:{} action:{}", aid, actionName, e);
            return BaseResp.fail(actionName + "异常：" + JmFailMessages.abbreviate(e.getMessage(), "请稍后重试"));
        }
    }

    private <T> void notifyResult(Consumer<BaseResp<T>> onComplete, BaseResp<T> result) {
        if (onComplete == null) {
            return;
        }
        try {
            onComplete.accept(result);
        } catch (Exception e) {
            log.error("JM漫画操作完成回调异常", e);
        }
    }

    @FunctionalInterface
    interface JmOperation<T> {
        BaseResp<T> execute() throws Exception;
    }

    /**
     * 任务体：把带泛型的操作与回调适配成队列可持有的形式
     * <p>
     * run/complete/onCancelled 都由队列在释放JM占用之后调用，保证"执行结束即可重新提交"与原有行为一致
     */
    private final class TaskBodyImpl<T> implements JmTaskQueue.TaskBody {

        private final String aid;
        private final String actionName;
        private final JmOperation<T> operation;
        private final Consumer<BaseResp<T>> onComplete;
        private volatile BaseResp<T> result;

        private TaskBodyImpl(String aid, String actionName, JmOperation<T> operation, Consumer<BaseResp<T>> onComplete) {
            this.aid = aid;
            this.actionName = actionName;
            this.operation = operation;
            this.onComplete = onComplete;
        }

        private BaseResp<T> getResult() {
            return result;
        }

        @Override
        public JmTaskQueue.TaskResult run() {
            BaseResp<T> baseResp = doExecute(aid, actionName, operation);
            this.result = baseResp;
            return baseResp.isSuccess()
                    ? JmTaskQueue.TaskResult.success(baseResp.getMsg())
                    : JmTaskQueue.TaskResult.fail(baseResp.getMsg());
        }

        @Override
        public void complete(JmTaskQueue.TaskResult taskResult) {
            if (result != null) {
                notifyResult(onComplete, result);
            }
        }

        @Override
        public void onCancelled(String message) {
            notifyResult(onComplete, BaseResp.fail(message));
        }
    }

    /**
     * 上报当前阶段，不在JM任务线程上时忽略
     */
    private void reportStage(String stage) {
        JmTaskQueue.ProgressReporter reporter = JmTaskContext.current();
        if (reporter != null) {
            reporter.stage(stage);
        }
    }

    /**
     * 任务封面地址，aid不是数字时返回null
     */
    private String buildTaskCoverUrl(String aid) {
        Long jmId = parseJmId(aid);
        return jmId == null ? null : buildCoverUrl(jmId, null);
    }

    /**
     * 任务展示名：优先本地已入库的名称，查不到时由前端回退显示 JM{aid}
     */
    private String resolveAlbumName(String aid) {
        Long jmId = parseJmId(aid);
        return jmId == null ? null : jmcomicSqliteService.findAlbumName(jmId);
    }

    /**
     * 内存中的JM任务快照(运行中/排队中/最近完成)
     */
    public JmTaskSnapshot listTasks() {
        JmTaskSnapshot snapshot = taskQueue.snapshot(isJmOperationParallel());
        // 本地封面图已下载的任务补上本地封面地址，前端优先展示它
        fillServerCoverUrl(snapshot.getRunningList());
        fillServerCoverUrl(snapshot.getQueuedList());
        fillServerCoverUrl(snapshot.getFinishedList());
        return snapshot;
    }

    /**
     * 任务封面优先展示本地已下载的封面图。
     * 本子未入库或本地封面文件不存在时该字段保持null，由前端回退到JM远程封面
     */
    private void fillServerCoverUrl(List<JmTaskInfo> tasks) {
        if (CollectionUtils.isEmpty(tasks)) {
            return;
        }
        for (JmTaskInfo task : tasks) {
            Long jmId = parseJmId(task.getAid());
            if (jmId != null) {
                task.setServerCoverUrl(jmcomicSqliteService.findServerCoverUrl(jmId));
                task.setServerCoverEncrypted(jmcomicSqliteService.findServerCoverEncrypted(jmId));
            }
        }
    }

    /**
     * 注册任务变化通知，用于向webui实时推送(由推送服务启动时注册)。
     * 回调在任务执行线程/队列线程上触发，实现必须轻量且非阻塞
     */
    public void setTaskChangeNotifier(Runnable changeNotifier) {
        taskQueue.setChangeNotifier(changeNotifier);
    }

    /**
     * 取消排队中的任务，正在执行的任务不支持取消
     *
     * @return null 表示取消成功，否则返回失败原因
     */
    public String cancelTask(String taskId) {
        JmTaskStatusEnum status = taskQueue.statusOf(taskId);
        if (status == null) {
            return "任务不存在或已结束";
        }
        if (status == JmTaskStatusEnum.RUNNING) {
            return "任务正在执行中，不支持取消";
        }
        if (status != JmTaskStatusEnum.QUEUED) {
            return "任务已结束，无需取消";
        }
        if (!taskQueue.cancel(taskId)) {
            return "任务取消失败，可能已经开始执行，请刷新后重试";
        }
        return null;
    }

    /**
     * 取消全部排队中的任务
     *
     * @return 实际取消数量
     */
    public int cancelQueuedTasks() {
        return taskQueue.cancelQueued();
    }

    /**
     * 重试已失败的任务。
     * <p>
     * "新建一个新任务"还是"复用原任务"？这里选择<b>新建</b>，原因：
     * <ul>
     *     <li>已结束的任务是队列里的历史记录（最近完成列表、成功/失败计数、任务id都被前端与推送引用），
     *         把它改回排队/运行会破坏这些不变量，还会让"最近完成"里少一条、计数器对不上</li>
     *     <li>该JM的占用在任务结束时已释放，重新执行需要重新占位；新任务id也让前端和推送能区分"哪一次执行"</li>
     *     <li>保留失败记录更利于排查（重试成功后旧记录仍在）</li>
     * </ul>
     * 下载任务的重试会带上"从失败的那一话开始"的起始话序号（只影响重试，不影响页面上的"下载漫画"按钮）；
     * 生成zip/pdf 的重试就是重新执行一次同样的动作
     *
     * @param taskId 失败任务的id，来自任务列表
     * @return 提交结果，失败时 msg 里是原因
     */
    public BaseResp<String> retryTask(String taskId) {
        JmTaskInfo task = taskQueue.findTask(taskId);
        if (task == null) {
            return BaseResp.fail("任务不存在或已过期（最近完成的任务只保留10分钟），无法重试");
        }
        if (!JmTaskStatusEnum.FAIL.name().equals(task.getStatus())) {
            return BaseResp.fail("只有失败的任务支持重试");
        }
        JmTaskAction action = JmTaskAction.fromCode(task.getAction());
        String aid = task.getAid();
        if (StringUtils.isBlank(aid)) {
            return BaseResp.fail("任务缺少JM ID，无法重试");
        }
        if (action == JmTaskAction.DOWNLOAD) {
            // 失败时正在下载的那一话（进度上报里记录的就是它），没有记录时从头开始
            int startChapter = task.getChapterIndex() == null ? 1 : Math.max(task.getChapterIndex(), 1);
            return manageDownloadAlbum(aid, startChapter);
        }
        if (action == JmTaskAction.GENERATE_ZIP) {
            return manageGenerateZip(aid);
        }
        if (action == JmTaskAction.GENERATE_PDF) {
            return manageGeneratePdf(aid);
        }
        return BaseResp.fail("该类型任务不支持重试");
    }

    /**
     * 下载漫画：从头开始（已经存在的图片会自动跳过）
     */
    public BaseResp<String> manageDownloadAlbum(String aid) {
        return manageDownloadAlbum(aid, 1);
    }

    /**
     * 下载漫画
     *
     * @param startChapter 从第几话开始下载（从1开始）。跳过的章节不会再请求章节详情与图片；
     *                     页面上的"下载漫画"按钮固定传1，只有"失败任务重试"会传失败的那一话
     */
    public BaseResp<String> manageDownloadAlbum(String aid, int startChapter) {
        int fromChapter = Math.max(startChapter, 1);
        return executeWithJmLock(aid, JmTaskAction.DOWNLOAD, resolveAlbumName(aid), () -> {
            BaseResp<Album> albumResp = requestAlbum(aid);
            if (!albumResp.isSuccess()) {
                return BaseResp.fail(albumResp.getMsg());
            }
            BaseResp<String> downloadResp = downloadAlbumWithoutLock(albumResp.getData(), fromChapter);
            if (!downloadResp.isSuccess()) {
                return downloadResp;
            }
            return BaseResp.success(fromChapter > 1 ? "下载漫画完成（从第" + fromChapter + "话续传）" : "下载漫画完成",
                    downloadResp.getData());
        });
    }

    public BaseResp<String> manageGenerateZip(String aid) {
        return executeWithJmLock(aid, JmTaskAction.GENERATE_ZIP, resolveAlbumName(aid), () -> {
            BaseResp<Album> albumResp = requestAlbum(aid);
            if (!albumResp.isSuccess()) {
                return BaseResp.fail(albumResp.getMsg());
            }
            BaseResp<File> zipResp = generateLocalAlbumZipWithoutLock(albumResp.getData());
            if (!zipResp.isSuccess()) {
                return BaseResp.fail(zipResp.getMsg());
            }
            return BaseResp.success(
                    zipResp.getMsg() + "，解压密码：" + describeArchivePassword(albumResp.getData().getId()),
                    zipResp.getData().getAbsolutePath());
        });
    }

    public BaseResp<String> manageGeneratePdf(String aid) {
        return executeWithJmLock(aid, JmTaskAction.GENERATE_PDF, resolveAlbumName(aid), () -> {
            BaseResp<Album> albumResp = requestAlbum(aid);
            if (!albumResp.isSuccess()) {
                return BaseResp.fail(albumResp.getMsg());
            }
            BaseResp<File> pdfResp = generateLocalAlbumPdfWithoutLock(albumResp.getData());
            if (!pdfResp.isSuccess()) {
                return BaseResp.fail(pdfResp.getMsg());
            }
            return BaseResp.success(
                    pdfResp.getMsg() + "，打开密码：" + describeArchivePassword(albumResp.getData().getId()),
                    pdfResp.getData().getAbsolutePath());
        });
    }


    /**
     * 下载并转zip
     * @param album
     * @return zip文件绝对路径
     * @throws Exception
     */
    public BaseResp<File> downloadAlbumAsZip(Album album) throws Exception {
        return downloadAlbumAsZip(album, null);
    }

    public BaseResp<File> downloadAlbumAsZip(Album album, Consumer<BaseResp<File>> onComplete) throws Exception {
        return executeWithJmLock(String.valueOf(album.getId()), JmTaskAction.GENERATE_ZIP, () -> {
            BaseResp<String> baseResp = this.downloadAlbumWithoutLock(album);
            if(!BaseResp.SUCCESS_CODE.equals(baseResp.getCode())){
                return BaseResp.fail(baseResp.getMsg());
            }
            return generateLocalAlbumZipWithoutLock(album);
        }, onComplete, album.getName());
    }

    private BaseResp<File> generateLocalAlbumZipWithoutLock(Album album) throws Exception {
        reportStage("打包zip");
        BaseResp<File> albumDirResp = getLocalAlbumDir(album);
        if (!albumDirResp.isSuccess()) {
            return BaseResp.fail(albumDirResp.getMsg());
        }
        File file = albumDirResp.getData();
        String zipFilePath = FileUtil.getJmcomicDir() + File.separator + (album.getAlbumFolderName() + ".zip");
        File zipFile = new File(zipFilePath);
        boolean oldFileDeleted = false;
        if(zipFile.exists()){
            FileUtil.deleteFile(zipFile);
            oldFileDeleted = true;
        }
        log.info("开始打包：{}", zipFile.getAbsolutePath());
//        ZipUtil.zip(albumDir,zipFilePath,StandardCharsets.UTF_8,false);
        long l = System.currentTimeMillis();
        try (ZipFile zip = new ZipFile(zipFile, this.resolveArchivePassword(album.getId()).toCharArray())){
            ZipParameters parameters = new ZipParameters();
            parameters.setEncryptFiles(true);
            parameters.setEncryptionMethod(EncryptionMethod.AES);
            parameters.setIncludeRootFolder(false);
            zip.setCharset(StandardCharsets.UTF_8);
            addChapterImagesToZip(zip, file, parameters);
        }
        log.info("打包完成：{} cost:{}", zipFile.getAbsolutePath(),(System.currentTimeMillis() - l));
        return BaseResp.success(oldFileDeleted ? "旧zip文件已删除，重新生成完成" : "zip生成完成", zipFile);
    }

    /**
     * 把本子目录下的章节图片写入 zip，包内路径是 {@code 第N话/00001.webp}（不套本子目录）。
     *
     * <p>规则对齐 Android 工程 {@code core/codec/ArchiveWriter.kt}：
     * <ul>
     *     <li>只打包**章节目录里的图片**——本子目录下的封面图、遗留的临时文件都不会混进包里；</li>
     *     <li>章节按 {@code 第N话} 序号升序、图片按去扩展名后的数字升序，解压出来就是阅读顺序；</li>
     *     <li>{@code includeRootFolder=false}、文件名 UTF-8、设了密码用 AES；</li>
     *     <li>本地图片可能是明文或加密文件，统一通过
     *         {@link JmImageCipherUtil#newDecryptingStream} 解密后流进去。</li>
     * </ul>
     *
     * <p>这里**不再重编码**图片：压缩开关在下载落盘时已经生效（见 {@code saveImg}），
     * 打包阶段再按 q85 压一遍只会多一次画质损失、把体积重新撑大。
     */
    private void addChapterImagesToZip(ZipFile zip, File albumDir, ZipParameters parameters) throws Exception {
        File[] chapterFiles = FileUtil.getDirectoryList(albumDir);
        if (chapterFiles == null || chapterFiles.length == 0) {
            return;
        }
        for (File chapterDir : sortFolders(Arrays.asList(chapterFiles))) {
            File[] imageFiles = FileUtil.getFileList(chapterDir.getAbsolutePath());
            if (imageFiles == null || imageFiles.length == 0) {
                continue;
            }
            for (File image : sortFiles(Arrays.asList(imageFiles))) {
                if (!isImageFile(image)) {
                    continue;
                }
                parameters.setFileNameInZip(chapterDir.getName() + "/" + image.getName());
                try (InputStream in = new BufferedInputStream(JmImageCipherUtil.newDecryptingStream(image))) {
                    zip.addStream(in, parameters);
                }
            }
        }
    }

    /**
     * 下载并转pdf
     * @param album
     * @return pdf文件绝对路径
     * @throws Exception
     */
    public BaseResp<File> downloadAlbumAsPdf(Album album) throws Exception {
        return downloadAlbumAsPdf(album, null);
    }

    public BaseResp<File> downloadAlbumAsPdf(Album album, Consumer<BaseResp<File>> onComplete) throws Exception {
        return executeWithJmLock(String.valueOf(album.getId()), JmTaskAction.GENERATE_PDF, () -> {
            BaseResp<String> baseResp = this.downloadAlbumWithoutLock(album);
            if(!BaseResp.SUCCESS_CODE.equals(baseResp.getCode())){
                return BaseResp.fail(baseResp.getMsg());
            }
            return generateLocalAlbumPdfWithoutLock(album);
        }, onComplete, album.getName());
    }

    private BaseResp<File> generateLocalAlbumPdfWithoutLock(Album album) throws Exception {
        reportStage("生成pdf");
        BaseResp<File> albumDirResp = getLocalAlbumDir(album);
        if (!albumDirResp.isSuccess()) {
            return BaseResp.fail(albumDirResp.getMsg());
        }
        File file = albumDirResp.getData();
        String pdfFileName = album.getAlbumFolderName() + ".pdf";
        String pdfFilePath = FileUtil.getJmcomicDir() + File.separator + pdfFileName;
        File pdfFile = new File(pdfFilePath);
        boolean oldFileDeleted = false;
        if(pdfFile.exists()){
            FileUtil.deleteFile(pdfFile);
            oldFileDeleted = true;
        }
        log.info("开始生成pdf文件 {}", pdfFilePath);
        long l = System.currentTimeMillis();
        this.albumToPdf(album.getId(), file, pdfFile);
        log.info("pdf文件生成完成 cost:{} {}",(System.currentTimeMillis() - l),pdfFilePath);
        return BaseResp.success(oldFileDeleted ? "旧pdf文件已删除，重新生成完成" : "pdf生成完成", pdfFile);
    }

    private BaseResp<File> getLocalAlbumDir(Album album) {
        if (album == null || StringUtils.isBlank(album.getAlbumFolderName())) {
            return BaseResp.fail("本子信息不完整");
        }
        File albumDir = new File(FileUtil.getJmcomicDir() + File.separator + album.getAlbumFolderName());
        if(!albumDir.exists() || !albumDir.isDirectory()){
            return BaseResp.fail("本子图片目录不存在，请先下载漫画图片");
        }
        if (!hasLocalAlbumImage(albumDir)) {
            return BaseResp.fail("本子图片目录中未发现图片，请先下载漫画图片");
        }
        return BaseResp.success(albumDir);
    }

    private boolean hasLocalAlbumImage(File albumDir) {
        File[] chapterDirs = FileUtil.getDirectoryList(albumDir);
        if (chapterDirs == null || chapterDirs.length == 0) {
            return false;
        }
        for (File chapterDir : chapterDirs) {
            File[] imageFiles = FileUtil.getFileList(chapterDir);
            if (imageFiles == null) {
                continue;
            }
            for (File imageFile : imageFiles) {
                if (isImageFile(imageFile)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isImageFile(File file) {
        if (file == null || !file.isFile()) {
            return false;
        }
        String extension = FileUtil.getFileExtension(file.getName());
        return StringUtils.equalsAny(extension, "webp", "jpg", "jpeg", "png", "gif", "bmp");
    }

    /**
     * 返回本子pdf文件路径
     * @param albumId 本子JM号，用于决定pdf保护密码（见 {@link #resolveArchivePassword(Long)}）
     * @param albumDir 本子文件夹
     * @return
     */
    public void albumToPdf(Long albumId, File albumDir,File outputFile) throws Exception {
        List<File> directoryList = this.sortFolders(Arrays.asList(FileUtil.getDirectoryList(albumDir)));
        // 图片流全部落到临时文件，避免几百页的图片数据在堆里累积（PDFBox 默认是纯内存）
        try (PDDocument document = new PDDocument(IOUtils.createTempFileOnlyStreamCache())){

            AccessPermission permission = new AccessPermission();
            permission.setCanModify(false);
            // 是否可以复制和提取内容
            permission.setCanExtractContent(false);
            permission.setCanExtractForAccessibility(false);
            String password = this.resolveArchivePassword(albumId);
            StandardProtectionPolicy policy = new StandardProtectionPolicy(password, password, permission);

//            SecurityHandler securityHandler = new StandardSecurityHandler(policy);
//            securityHandler.prepareDocumentForEncryption(document);
//            PDEncryption encryptionOptions = new PDEncryption();
//            encryptionOptions.setSecurityHandler(securityHandler);
//            document.setEncryptionDictionary(encryptionOptions);

            policy.setEncryptionKeyLength(128);
            // 只设 keyLength 会被静默忽略（实际产出 40 位 RC4），必须同时 preferAES 才是 AES-128
            policy.setPreferAES(true);
            document.protect(policy);

            PDDocumentOutline documentOutline = new PDDocumentOutline();
            document.getDocumentCatalog().setDocumentOutline(documentOutline);
            PDOutlineItem rootOutline = new PDOutlineItem();
            rootOutline.setTitle("目录");
            documentOutline.addLast(rootOutline);

            for (File folder : directoryList) {
                String chapterTitle = folder.getName();

                // 创建章节书签
                PDOutlineItem chapterOutline = new PDOutlineItem();
                chapterOutline.setTitle(chapterTitle);
                rootOutline.addLast(chapterOutline);

                // 处理章节内图片
                int chapterStartPage = document.getNumberOfPages();
                List<File> images = this.sortFiles(Arrays.asList(FileUtil.getFileList(folder.getAbsolutePath())));
                log.info("生成pdf章节 图片数:{} name:{}",images.size(), this.getChapterNameInLog(folder));
                for (File image : images) {
                    this.addImageToPdf(document, image);
                }

                // 设置章节跳转目标（最后一个页面）
                if (!images.isEmpty()) {
                    PDPageDestination destination = new PDPageFitWidthDestination();
                    destination.setPage(document.getPage(chapterStartPage));
                    chapterOutline.setDestination(destination);
                }
            }

            document.getDocumentCatalog().setPageMode(PageMode.USE_OUTLINES);
            document.save(outputFile);
        }
    }

    private String getChapterNameInLog(File chapterFile) {
        return chapterFile.getParentFile().getName() + File.separator + chapterFile.getName();
    }

    /**
     * 把一张图写入 PDF（可能因超过单页上限被切成多页）。
     * <p>
     * 编码方式跟 {@code jm.image.compress.enabled} 一致：
     * <ul>
     *   <li>true：解码后按 JPEG q90 有损内嵌，体积与 Android 端默认导出的 PDF 同一量级；</li>
     *   <li>false：无损 Flate 内嵌，像素完全不变（体积会大很多）。</li>
     * </ul>
     * 页面尺寸 = 图片像素尺寸；宽度超过 {@link #PDF_MAX_PAGE_SIDE} 时等比缩小，
     * 高度超过时按高度均匀切片（与 Android {@code PdfPagePlan} 一致）。
     */
    private void addImageToPdf(PDDocument document, File imageFile) throws IOException {
        BufferedImage bufferedImage;
        try (InputStream in = new BufferedInputStream(JmImageCipherUtil.newDecryptingStream(imageFile))) {
            bufferedImage = ImageIO.read(in);
        }
        if (bufferedImage == null) {
            throw new IOException("无法解码JM图片：" + imageFile.getAbsolutePath());
        }
        try {
            addImagePages(document, bufferedImage);
        } finally {
            bufferedImage.flush();
        }
    }

    private void addImagePages(PDDocument document, BufferedImage source) throws IOException {
        int width = source.getWidth();
        int height = source.getHeight();

        // 只有宽度超限才整体缩小；高度靠切片解决
        float scale = width > PDF_MAX_PAGE_SIDE ? (float) PDF_MAX_PAGE_SIDE / width : 1f;
        int pageWidth = Math.max(1, Math.round(width * scale));
        int scaledHeight = Math.max(1, Math.round(height * scale));
        int sliceCount = Math.min(PDF_MAX_SLICES,
                Math.max(1, (int) Math.ceil((double) scaledHeight / PDF_MAX_PAGE_SIDE)));
        boolean compress = Configs.getBool(ConfigKey.JM_IMAGE_COMPRESS_ENABLED, true);

        for (int i = 0; i < sliceCount; i++) {
            int pageTop = i * scaledHeight / sliceCount;
            int pageBottom = (i + 1) * scaledHeight / sliceCount;
            int pageHeight = Math.max(1, pageBottom - pageTop);

            BufferedImage slice = source;
            if (sliceCount > 1) {
                int sourceY = Math.min(height - 1, Math.max(0, Math.round(pageTop / scale)));
                int sourceBottom = Math.min(height, Math.max(sourceY + 1, Math.round(pageBottom / scale)));
                slice = source.getSubimage(0, sourceY, width, sourceBottom - sourceY);
            }

            PDImageXObject image = compress
                    ? JPEGFactory.createFromImage(document, slice, JM_PDF_JPEG_QUALITY)
                    : LosslessFactory.createFromImage(document, slice);
            PDPage page = new PDPage(new PDRectangle(pageWidth, pageHeight));
            document.addPage(page);

            try (PDPageContentStream contentStream = new PDPageContentStream(document, page)) {
                contentStream.drawImage(image, 0, 0, pageWidth, pageHeight);
            }
        }
    }

    private List<File> sortFolders(List<File> folders) {
        folders.sort((f1, f2) -> {
            int num1 = extractChapterNumber(f1.getName().split("_")[0]);
            int num2 = extractChapterNumber(f2.getName().split("_")[0]);
            return Integer.compare(num1, num2);
        });
        return folders;
    }

    private List<File> sortFiles(List<File> files) {
        files.sort((f1, f2) -> {
            int num1 = extractImageNumber(FileUtil.getBaseName(f1.getName()));
            int num2 = extractImageNumber(FileUtil.getBaseName(f2.getName()));
            return Integer.compare(num1, num2);
        });
        return files;
    }

    public static List<String> sortImageFiles(List<String> imageFiles) {
        if (CollectionUtils.isEmpty(imageFiles)) {
            return Collections.emptyList();
        }
        return imageFiles.stream()
                .filter(StringUtils::isNotBlank)
                .sorted(Comparator.comparingInt(e -> extractImageNumber(FileUtil.getBaseName(e))))
                .collect(Collectors.toList());
    }

    // 提取章节编号（从"第X话"格式中提取数字）
    private int extractChapterNumber(String folderName) {
        Pattern pattern = Pattern.compile("第(\\d+)话");
        Matcher matcher = pattern.matcher(folderName);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    public static int extractImageNumber(String imageName) {
        int n = 0;
        try {
            n = Integer.parseInt(imageName);
        }catch (NumberFormatException e) {
            DbLog.error(BusinessModuleEnum.JMCOMIC,
                    "从imageName提取数字异常：{} errMsg:{}",imageName,e.getMessage());
        }
        return n;
    }

    /**
     * 返回本子文件夹名称
     * @param album
     * @return 文件夹名称
     * @throws Exception
     */
    public BaseResp<String> downloadAlbum(Album album) throws Exception {
        return executeWithJmLock(String.valueOf(album.getId()), JmTaskAction.DOWNLOAD, album.getName(),
                () -> downloadAlbumWithoutLock(album));
    }

    /**
     * 下载jm封面
     * @param jmId
     * @param albumPath
     * @param domain 域名=null的时候，默认使用第一个域名，若败会切换第二个域名再次重试，每个域名的重试次数=maxAttempt；指定域名则不会切换域名重试
     * @param maxAttempt 重试次数
     * @return
     */
    private File downloadCoverImage(Long jmId, String albumPath, String domain, int maxAttempt){
        String suffix = ".jpg";
        File file = new File(albumPath + File.separator + jmId + suffix);
        if (file.exists() && file.isFile() && file.length() > 0
                && cn.hutool.core.io.FileUtil.pathEndsWith(file, suffix)) {
            // 封面图文件已经存在
            return file;
        }
        cn.hutool.core.io.FileUtil.del(file);
        String imgUrl = buildCoverUrl(jmId, domain);
        boolean encrypt = JmImageCipherUtil.isEnabled();
        File tmpFile = encrypt ? new File(file.getAbsolutePath() + ".tmp") : null;
        File downloadTarget = encrypt ? tmpFile : file;
        try {
            boolean result = RetryUtil.retry(maxAttempt, 100, false,
                    // 网络超时需要重试
                    JmcomicService::isNetworkTimeout,
                    _result -> !_result,
                    () -> {
                        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(imgUrl))
                                .timeout(IMAGE_REQUEST_TIMEOUT)
                                .header("User-Agent", USER_AGENT)
                                .GET()
                                .build();
                        HttpResponse<InputStream> response = IMAGE_HTTP_CLIENT.send(httpRequest,
                                HttpResponse.BodyHandlers.ofInputStream());
                        try (InputStream in = response.body()) {
                            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                                return false;
                            }
                            Files.createDirectories(downloadTarget.toPath().getParent());
                            Files.copy(in, downloadTarget.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        }
                        return downloadTarget.exists() && downloadTarget.length() > 0;
                    }
            );
            // 下载成功后按当前配置加密落盘
            if (result && encrypt && tmpFile.exists() && tmpFile.length() > 0) {
                JmImageCipherUtil.encryptFile(tmpFile, file);
            }
        } catch (Exception e) {
            if (StringUtils.isNotBlank(domain)) {
                // 指定了域名下载失败 则不再重试 直接返回
                DbLog.error(BusinessModuleEnum.JMCOMIC, "下载jm封面异常(指定了域名) imgUrl:{} error:{}",imgUrl,e.getMessage(),e);
                return file;
            }
            DbLog.error(BusinessModuleEnum.JMCOMIC, "下载jm封面异常 imgUrl:{} error:{}",imgUrl,e.getMessage(),e);
            // 切换域名重试
            downloadCoverImage(jmId, albumPath, COVER_DOMAIN, maxAttempt);
        } finally {
            if (tmpFile != null) {
                cn.hutool.core.io.FileUtil.del(tmpFile);
            }
        }
        return file;
    }

    private BaseResp<String> downloadAlbumWithoutLock(Album album) throws Exception {
        return downloadAlbumWithoutLock(album, 1);
    }

    /**
     * 下载本子全部章节
     *
     * @param startChapter 从第几话开始（从1开始）：失败任务重试时传失败的那一话，
     *                     前面的话直接跳过（不再请求章节详情、不再下载图片）；
     *                     页面上的"下载漫画"传1，行为与之前完全一致
     */
    private BaseResp<String> downloadAlbumWithoutLock(Album album, int startChapter) throws Exception {
        String aid = String.valueOf(album.getId());
        if (CollectionUtils.isEmpty(album.getSeries())) {
            Series series = new Series();
            series.setSort("1");
            series.setTitle("第1话");
            series.setId(aid);
            album.setSeries(Collections.singletonList(series));
        }
        String albumPath = FileUtil.getJmcomicDir() + File.separator + album.getAlbumFolderName();
        int fromChapter = Math.max(startChapter, 1);
        log.info("开始下载：jm{} 共{}话，从第{}话开始", aid, album.getSeries().size(), fromChapter);
        JmTaskQueue.ProgressReporter reporter = JmTaskContext.current();
        reportStage("下载漫画图片");
        int chapterTotal = album.getSeries().size();
        int chapterIndex = 0;
        try (ExecutorService executor = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor())){
            executor.execute(() -> {
                this.downloadCoverImage(album.getId(), albumPath, null, 4);
            });
            for (Series series : album.getSeries()) {
                series.setTitle("第" + series.getSort() +"话");
                chapterIndex++;
                if (chapterIndex < fromChapter) {
                    // 重试续传：失败话之前的章节已经在盘上了，不必再请求一次
                    continue;
                }
                if (reporter != null) {
                    // 新的一话开始，先清掉上一话的图片进度，避免显示上一话的残留数据
                    reporter.chapter(chapterIndex, chapterTotal, series.getTitle());
                    reporter.chapterImages(0, 0);
                }
                try {
                    String chapterPath = this.getChapterPath(albumPath, series);
                    reportStage("获取章节图片列表");
                    Chapter chapter = this.requestChapter(series.getId());
                    jmcomicSqliteService.saveOrUpdateChapterImages(album.getId(), chapter, series);
                    this.downloadChapter(chapter,chapterPath,series.getTitle(),-1, executor);
//                        System.gc();
                }catch (Exception e) {
                    DbLog.error(BusinessModuleEnum.JMCOMIC,
                            "下载章节异常 AlbumId:{}\nChapter:{}",aid, series.getId(), e);
                    return BaseResp.fail(StrFormatter.format("下载章节异常：{} \n{}", series.getTitle(),
                            JmFailMessages.abbreviate(e.getMessage(), "请稍后重试")));
                }
            }
        }
        // 校验本次下载起始的那一话确实落了图片，避免"全失败却报成功"；
        // 正常下载起始话就是第1话，与原来的行为一致
        int checkIndex = Math.min(fromChapter, album.getSeries().size()) - 1;
        String chapterPath = this.getChapterPath(albumPath, album.getSeries().get(checkIndex));
        File chapterPathFile = new File(chapterPath);
        File[] files = null;
        if(!chapterPathFile.exists()
                || (files = chapterPathFile.listFiles(File::isFile)) == null
                || files.length == 0) {
            return BaseResp.fail("【JM"+aid+"】下载失败");
        }
        return BaseResp.success(album.getAlbumFolderName());
    }


    private String getChapterPath(String albumPath, Series series){
        String title = StringUtils.isNotBlank(series.getTitle()) ? series.getTitle() : StringUtils.isNotBlank(series.getName()) ? series.getName() : series.getId();
        return albumPath + File.separator + title;
    }

    public void downloadChapter(Chapter chapter, String chapterPath,String seriesTitle,int lastCount,
                                ExecutorService executor) {
        List<String> images = chapter.getImages();
        if (CollectionUtils.isEmpty(images)) {
            log.error("该章节无图片 c:{}",JSONObject.toJSONString(chapter));
            return;
        }
        final JmTaskQueue.ProgressReporter reporter = JmTaskContext.current();
        reportStage("下载漫画图片");
        long chapterId = chapter.getId();
        long scrambleId = this.getScrambleId(chapterId);

        List<DownloadParam> downloadParams = images.stream().map(filename -> {
            DownloadParam downloadParam = new DownloadParam();
            downloadParam.setImgFile(new File(chapterPath + File.separator + filename));
            downloadParam.setImgUrl(buildImgUrl(chapterId, filename));
            downloadParam.setFilename(filename);

            String ext = FileUtil.getFileExtension(filename);
            if(!"webp".equals(ext)) {
                return downloadParam;
            }
            String filenameWithoutExt = FileUtil.getBaseName(filename);
            downloadParam.setBlockNum(this.calculateBlockNum(scrambleId, chapterId, filenameWithoutExt));
            return downloadParam;
        }).filter(e -> !e.getImgFile().exists())
                .collect(Collectors.toList());
        if (CollectionUtils.isEmpty(downloadParams)) {
            log.info("该章节无需下载图片：{}", this.getChapterNameInLog(new File(chapterPath)));
            if (reporter != null) {
                // 图片都已存在，本话进度直接拉满
                reporter.chapterImages(images.size(), images.size());
            }
            return;
        }
        if (downloadParams.size() == lastCount) {
            log.error("本次需下载数和上次需下载数相同，终止下载：{}", this.getChapterNameInLog(new File(chapterPath)));
            return;
        }
        if (reporter != null) {
            // 重试递归时会重新进入本方法，这里按磁盘上已有的图片重算进度基数，保证进度不会回退也不会重复累加
            reporter.chapterImages(images.size(), images.size() - downloadParams.size());
        }
        CountDownLatch countDownLatch = new CountDownLatch(downloadParams.size());
        FileUtil.mkdirs(chapterPath);
        List<List<DownloadParam>> lists = CollectionUtil.split(downloadParams, getThreads());
        int poolSize = lists.size();
        List<CompletableFuture<Void>> taskList = lists.stream().map(list -> {
            return CompletableFuture.runAsync(() -> {
                list.forEach(param -> {
                    String imgUrl = param.getImgUrl();
                    String tmpFilePath = param.getImgFile().getAbsolutePath() + ".tmp";
                    File tmpImgFile = new File(tmpFilePath);

                    this.downloadImage(imgUrl,tmpImgFile);
                    if (!tmpImgFile.exists() || tmpImgFile.length() == 0) {
                        log.error("下载的临时文件不存在或size=0 imgUrl={} tmpFilePath={}", imgUrl, tmpFilePath);
                        return;
                    }
                    try {
                        this.saveImg(param.getBlockNum(), tmpImgFile, param.getImgFile());
                        log.info("保存图片成功：{} path={}", imgUrl, param.getImgFile().getAbsolutePath());
                        countDownLatch.countDown();
                        if (reporter != null) {
                            reporter.imageDownloaded();
                        }
                    }catch (Exception e) {
                        DbLog.error(BusinessModuleEnum.JMCOMIC,
                                "保存图片异常：{}", JSONObject.toJSONString(param),e);
                    }finally {
                        tmpImgFile.delete();
                    }
                });
            }, executor);
        }).toList();
        log.info("开始下载【{}】 线程数：{}",seriesTitle, poolSize);
        long l = System.currentTimeMillis();
        taskList.forEach(CompletableFuture::join);
        log.info("【{}】下载完成 cost:{}", seriesTitle,(System.currentTimeMillis() - l));
        long count = countDownLatch.getCount();
        if (count > 0) {
            log.info("本章【{}】剩余数量：{} 开始下载剩余图片", seriesTitle,count);
            this.downloadChapter(chapter, chapterPath, seriesTitle,downloadParams.size(), executor);
        }
    }

    /**
     * 下载图片返回字节数组
     * @param imgUrl
     * @return
     */
    public byte[] downloadImage(String imgUrl) {
        log.debug("开始下载图片：{}", imgUrl);
        long l = System.currentTimeMillis();
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(imgUrl))
                .timeout(IMAGE_REQUEST_TIMEOUT)
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response = IMAGE_HTTP_CLIENT.send(httpRequest,
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.error("下载jm图片响应异常 status={} imgUrl={}", response.statusCode(), imgUrl);
                return null;
            }
            byte[] res = response.body();
            log.debug("下载图片完成：{} cost:{}", imgUrl, (System.currentTimeMillis() - l));
            return res;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("下载jm图片被中断 {}", imgUrl, e);
        } catch (IOException e) {
            if (isNetworkTimeout(e)) {
                log.error("下载jm图片超时 {}", imgUrl, e);
            } else {
                log.error("下载jm图片网络异常 {}", imgUrl, e);
            }
        }
        return null;
    }

    /**
     * 将图片下载 并且保存到指定文件
     * @param imgUrl
     * @param tmpImgFile
     */
    public void downloadImage(String imgUrl, File tmpImgFile) {
        log.debug("开始下载图片：{}", imgUrl);
        long l = System.currentTimeMillis();
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(imgUrl))
                .timeout(IMAGE_REQUEST_TIMEOUT)
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = IMAGE_HTTP_CLIENT.send(httpRequest,
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    log.error("下载jm图片响应异常 status={} imgUrl={}", response.statusCode(), imgUrl);
                    return;
                }
                Files.copy(in, tmpImgFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            log.debug("下载图片完成：{} cost:{}", imgUrl, (System.currentTimeMillis() - l));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("下载jm图片被中断 {}", imgUrl, e);
        } catch (IOException e) {
            if (isNetworkTimeout(e)) {
                log.error("下载jm图片超时 {}", imgUrl, e);
            } else {
                log.error("下载jm图片网络异常 {}", imgUrl, e);
            }
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.JMCOMIC,
                    "下载jm图片异常 imgUrl={} tmpImgFile={}", imgUrl, tmpImgFile.getAbsolutePath(), e);
        }
    }

    public int calculateBlockNum(long scrambleId, long chapterId, String filename) {
        if (chapterId < scrambleId) {
            return 0;
        }
        if (chapterId < 268_850) {
            return 10;
        }
        int x = (chapterId < 421_926) ? 10 : 8;
        String md5Hex = DigestUtils.md5Hex(chapterId + filename);
        char lastChar = md5Hex.charAt(md5Hex.length() - 1);
        int blockNum = (int)lastChar % x;
        blockNum = blockNum * 2 + 2;
        return blockNum;
    }

    /**
     * 把下载到的图片落盘。
     *
     * <p>是否需要重编码完全按解扰结果决定（对齐 Android 工程
     * {@code core/codec/ArchiveWriter.kt} 的 {@code reencode} 判定与
     * {@code docs/android-app-plan.md} 的 A6 决议）：
     * <ul>
     *   <li><b>blockNum == 0</b>（未加扰章节 / 非 webp 的原图）：站点字节原样落盘，**不重新编码**。
     *       站点的图本来就是压好的（官方页面常见几十 KB），decode→q85 重编码只会把它撑大
     *       （对同一张图实测 +9%～+25%，jpg 还会被硬转成 WebP 却留着原扩展名）。</li>
     *   <li><b>blockNum &gt; 0</b>：必须解码 → 解扰 → 按 {@code jm.image.compress.enabled}
     *       编码（有损 q85 / 无损 q100）。这是唯一能拿到可显示图片的办法。</li>
     * </ul>
     */
    private void saveImg(int blockNum, byte[] bytes, File file) throws Exception {
        if (blockNum <= 0) {
            saveOriginalBytes(bytes, file);
            return;
        }
        BufferedImage srcImg = ImageIO.read(new ByteArrayInputStream(bytes));
        if (srcImg == null) {
            throw new IOException("无法解码JM图片：内容不是可识别的图片格式");
        }
        saveImage(stitchImg(srcImg, blockNum), file);
    }

    private void saveImg(int blockNum, File tmpImgFile, File file) throws Exception {
        if (blockNum <= 0) {
            saveOriginalFile(tmpImgFile, file);
            return;
        }
        try (InputStream fileInputStream = Files.newInputStream(tmpImgFile.toPath())) {
            BufferedImage srcImg = ImageIO.read(fileInputStream);
            if (srcImg == null) {
                throw new IOException("无法解码JM图片：" + tmpImgFile.getAbsolutePath());
            }
            saveImage(stitchImg(srcImg, blockNum), file);
        }
    }

    /**
     * 未解扰的图片按站点原始字节落盘，只做（可选的）本地加密，不碰像素。
     */
    private void saveOriginalFile(File source, File target) throws IOException {
        if (JmImageCipherUtil.isEnabled()) {
            JmImageCipherUtil.encryptFile(source, target);
            return;
        }
        Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * 未解扰的图片按站点原始字节落盘（字节版，见 {@link #saveOriginalFile(File, File)}）。
     */
    private void saveOriginalBytes(byte[] bytes, File target) throws IOException {
        if (JmImageCipherUtil.isEnabled()) {
            try (OutputStream outputStream = JmImageCipherUtil.newEncryptingStream(target)) {
                outputStream.write(bytes);
            } catch (IOException e) {
                Files.deleteIfExists(target.toPath());
                throw e;
            }
            return;
        }
        Files.write(target.toPath(), bytes);
    }

    private void saveImage(BufferedImage image, File file) throws IOException {
        if (JmImageCipherUtil.isEnabled()) {
            try (OutputStream outputStream = JmImageCipherUtil.newEncryptingStream(file)) {
                writeWebp(image, outputStream);
            }
        } else {
            try (OutputStream outputStream = Files.newOutputStream(file.toPath())) {
                writeWebp(image, outputStream);
            }
        }
    }

    /**
     * 解扰后的图片写入WebP，编码参数对齐 Android 工程
     * {@code core/codec/ImageCodec.kt}：有损 {@code LOSSY_WEBP_QUALITY = 85}、
     * 无损 {@code QUALITY_LOSSLESS = 100}（libwebp 的 quality 参数，0～100）。
     * <p>
     * 压缩开关只影响新下载的图片：true=有损q85（体积与站点原始图同一量级），false=无损（像素不变、体积大）。
     */
    private void writeWebp(BufferedImage image, OutputStream outputStream) throws IOException {
        boolean compress = Configs.getBool(ConfigKey.JM_IMAGE_COMPRESS_ENABLED, true);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("webp").next();
        try (ImageOutputStream imageOutputStream = ImageIO.createImageOutputStream(outputStream)) {
            writer.setOutput(imageOutputStream);
            WebPWriteParam writeParam = (WebPWriteParam) writer.getDefaultWriteParam();
            if (compress) {
                writeParam.setCompressionType(CompressionType.Lossy);
                writeParam.setCompressionQuality(JM_WEBP_LOSSY_QUALITY);
            } else {
                writeParam.setCompressionType(CompressionType.Lossless);
                // 与 ImageCodec.QUALITY_LOSSLESS 一致：默认的 0.75 只是"压缩努力程度"，显式写 100 才对齐安卓
                writeParam.setCompressionQuality(JM_WEBP_LOSSLESS_QUALITY);
            }
            writer.write(null, new IIOImage(image, null, null), writeParam);
        } finally {
            writer.dispose();
        }
    }

    private BufferedImage stitchImg(BufferedImage srcImg, int blockNum) {
        int width = srcImg.getWidth();
        int height = srcImg.getHeight();

        // 创建与原图相同类型和尺寸的目标图像
        BufferedImage stitchedImg = new BufferedImage(
                width,
                height,
                srcImg.getType()
        );

        if (blockNum < 1) {
            return srcImg; // 无效块数直接返回原图
        }

        int remainderHeight = height % blockNum;
        WritableRaster dstRaster = stitchedImg.getRaster();
        Raster srcRaster = srcImg.getRaster();

        for (int i = 0; i < blockNum; i++) {
            // 计算当前块高度
            int blockHeight = height / blockNum;

            // 处理第一个块的特殊情况（包含余数）
            if (i == 0) {
                blockHeight += remainderHeight;
            }

            // 计算源图像和目标图像的Y轴起始位置
            int srcYStart = (i == 0)
                    ? (height - blockHeight)
                    : (height - blockHeight * (i + 1) - remainderHeight);

            int dstYStart = (i == 0)
                    ? 0
                    : (blockHeight * i + remainderHeight);

            copyImageBlock(
                    srcRaster,
                    dstRaster,
                    0, srcYStart,
                    0, dstYStart,
                    width, blockHeight
            );
        }

        return stitchedImg;
    }
    private void copyImageBlock(
            Raster srcRaster,
            WritableRaster dstRaster,
            int srcX, int srcY,
            int dstX, int dstY,
            int width, int height) {
        int[] srcBuffer = new int[width];
        for (int y = 0; y < height; y++) {
            // 读取源图像行
            srcRaster.getDataElements(srcX, srcY + y, width, 1, srcBuffer);
            // 写入目标图像行
            dstRaster.setDataElements(dstX, dstY + y, width, 1, srcBuffer);
        }
    }


    /**
     * 构建本子文件夹名称，名称会直接作为文件夹名落盘，必须同时兼容windows和linux。
     * <p>
     * 规则：
     * <ol>
     *     <li>本子名为空时使用jm号(aid)兜底</li>
     *     <li>过滤windows非法字符{@code \ / : * ? " < > |}、控制字符、首尾空白以及windows下不能作为结尾的点和空格
     *         (linux只禁止'/'，但统一按更严格的windows规则处理，保证两个平台落盘名称一致)</li>
     *     <li>按长度为 {@link ConfigKey#JM_ALBUM_NAME_MAX_LENGTH} 的字节数截断，按字符边界截断，不会截出半个字符</li>
     *     <li>追加 {@code _JM{aid}} 后缀，后缀不受长度限制，保证同一个jm号有唯一的文件夹名</li>
     * </ol>
     *
     * @param albumName 本子名称(接口响应字段)
     * @param aid       jm号
     * @return 本子文件夹名称(如 {@code 标题_JM480854})
     */
    protected String buildAlbumFolderName(String albumName, String aid) {
        int maxBytes = Configs.getInt(ConfigKey.JM_ALBUM_NAME_MAX_LENGTH, Integer.parseInt(ConfigKey.JM_ALBUM_NAME_MAX_LENGTH.getDefaultValue()));
        String suffix = "_JM" + aid;
        // 后缀不参与截断，先按总数上限扣除后缀占用，避免整个名字(fileName+suffix)超过文件系统单个名字的字节上限
        String baseName = FileUtil.sanitizeFileName(albumName, aid, maxBytes - suffix.getBytes(StandardCharsets.UTF_8).length);
        return baseName + suffix;
    }

    /**
     * 根据jm号查询本子详情(简体中文)
     * @param aid jm号
     * @return 本子详情
     */
    public BaseResp<Album> requestAlbum(String aid) {
        return requestAlbum(aid, JmApiLanguage.DEFAULT);
    }

    /**
     * 根据jm号查询本子详情
     * @param aid jm号
     * @param language 接口语言，决定本子名/标签/简介等中文文案的形态，null=简体中文
     * @return 本子详情
     */
    public BaseResp<Album> requestAlbum(String aid, JmApiLanguage language) {
        try {
            reportStage("请求本子详情");
            String url = "https://" + this.getJmApiDomain() + "/album";
            long ts = System.currentTimeMillis() / 1000;
            HttpHeaders headerParam = headerParam(ts);

            HashMap<String, Object> urlParam = new HashMap<>();
            urlParam.put("id", aid);
            withLanguage(urlParam, language);

            String s = buildUrlWithQuery(url, urlParam);
            // 网络超时按 jm.request.album.retry 重试；ts 不变，重试拿到的响应仍能正常解密
            String body = withTimeoutRetry(Configs.getInt(ConfigKey.JM_REQUEST_ALBUM_RETRY, 0),
                    () -> executeGet(s, headerParam));
            JSONObject jsonObject = parseJmBody(body, "/album");
            String encryptedData = requireData(jsonObject, "/album");

            if (Objects.equals("[]", encryptedData)) {
                return BaseResp.fail("未搜索到：JM" + aid);
            }

            String data = decryptData(ts, encryptedData);
            Album album = JSONObject.parseObject(data, Album.class);

            String albumFolderName = buildAlbumFolderName(album.getName(), aid);
            album.setAlbumFolderName(albumFolderName);
            jmcomicSqliteService.saveOrUpdateAlbum(album, data);
            JmTaskQueue.ProgressReporter reporter = JmTaskContext.current();
            if (reporter != null) {
                // 提交任务时本地可能还没有记录，拿到详情后补上展示名
                reporter.albumName(album.getName());
            }
            return BaseResp.success(album);
        } catch (IllegalStateException e) {
            // JM接口返回异常（网关错误页/上游故障/响应格式变化），提示在 parseJmBody 里已加工成短句
            return BaseResp.fail(e.getMessage());
        } catch (Exception e) {
            log.error("请求/album异常",e);
            return BaseResp.fail("请求本子详情失败：" + JmFailMessages.abbreviate(e.getMessage(), "请稍后重试"));
        }
    }

    /**
     * 根据本子名称搜索(简体中文，第1页)
     * @param name jm后端会截取前8个字符串去搜索
     * @param sort 排序方式，见 {@link JmSearchSortEnum}，为空时按默认排序
     * @return 搜索结果
     */
    public SearchResp search(String name, JmSearchSortEnum sort) throws Exception {
        return search(name, sort, DEFAULT_SEARCH_PAGE);
    }

    /**
     * 根据本子名称搜索(分页，简体中文)
     * @param name jm后端会截取前8个字符串去搜索
     * @param sort 排序方式，见 {@link JmSearchSortEnum}，为空时按默认排序
     * @param page 页码，从1开始，JM接口每页固定80条
     */
    public SearchResp search(String name, JmSearchSortEnum sort, int page) throws Exception {
        return search(name, sort, page, JmApiLanguage.DEFAULT);
    }

    /**
     * 根据本子名称搜索(分页)
     * @param name jm后端会截取前8个字符串去搜索
     * @param sort 排序方式，见 {@link JmSearchSortEnum}，为空时按默认排序
     * @param page 页码，从1开始，JM接口每页固定80条
     * @param language 接口语言，决定分类名/简介等中文文案的形态，null=简体中文
     */
    public SearchResp search(String name, JmSearchSortEnum sort, int page, JmApiLanguage language) throws Exception {
        String url = "https://" + this.getJmApiDomain() + "/search";
        long ts = System.currentTimeMillis() / 1000;
        HttpHeaders headerParam = headerParam(ts);

        HashMap<String, Object> urlParam = new HashMap<>();
        urlParam.put("main_tag", 0);
        urlParam.put("search_query", name);
        urlParam.put("page", page < 1 ? DEFAULT_SEARCH_PAGE : page);
        urlParam.put("o", (sort == null ? JmSearchSortEnum.DEFAULT : sort).getSort());
        withLanguage(urlParam, language);
        String s = buildUrlWithQuery(url, urlParam);
        // 网络超时按 jm.request.search.retry 重试
        String body = withTimeoutRetry(Configs.getInt(ConfigKey.JM_REQUEST_SEARCH_RETRY, 0),
                () -> executeGet(s, headerParam));
        JSONObject jsonObject = parseJmBody(body, "/search");
        String data = decryptData(ts, requireData(jsonObject, "/search"));
        return JSONObject.parseObject(data, SearchResp.class);
    }

    /**
     * 管理端JM在线搜索：分页交给JM服务器，另外补上封面地址和"是否已入库"标识
     * <p>
     * 语言取请求里的 {@link JmAlbumOnlineSearchReq#getLanguage()}，不传或非法时按简体中文
     */
    public JmAlbumOnlineSearchResp onlineSearch(JmAlbumOnlineSearchReq request) throws Exception {
        String name = request == null ? null : request.getName();
        if (StringUtils.isBlank(name)) {
            throw new IllegalArgumentException("请输入搜索关键字");
        }
        // 前端传的是排序code，这里统一转成枚举，非法值回落默认排序
        JmSearchSortEnum sort = JmSearchSortEnum.getOrDefault(request.getSort());
        int page = (request.getPage() == null || request.getPage() < 1) ? DEFAULT_SEARCH_PAGE : request.getPage();
        JmApiLanguage language = JmApiLanguage.getOrDefault(request.getLanguage());
        SearchResp searchResp = search(name.trim(), sort, page, language);
        if (searchResp == null) {
            throw new IllegalStateException("JM搜索接口未返回数据");
        }

        List<SearchResp.ContentItem> content = CollectionUtils.isEmpty(searchResp.getContent())
                ? Collections.emptyList()
                : searchResp.getContent().stream().filter(Objects::nonNull).toList();
        Set<Long> localIds = jmcomicSqliteService.existsAlbumIds(content.stream()
                .map(e -> parseJmId(e.getId()))
                .filter(Objects::nonNull)
                .toList());

        long total = parseSearchTotal(searchResp.getTotal());
        JmAlbumOnlineSearchResp resp = new JmAlbumOnlineSearchResp();
        resp.setSearchQuery(searchResp.getSearchQuery());
        resp.setTotal(total);
        resp.setPage(page);
        resp.setPageSize(SEARCH_PAGE_SIZE);
        resp.setTotalPage((int) ((total + SEARCH_PAGE_SIZE - 1) / SEARCH_PAGE_SIZE));
        resp.setContent(content.stream().map(e -> toOnlineSearchItem(e, localIds)).toList());
        saveSearchHistory(name.trim(), sort, page, resp);
        return resp;
    }

    /**
     * 记录本次在线搜索(条件+结果概要+结果快照)，保存条数见 jm.search.history.limit
     */
    private void saveSearchHistory(String name, JmSearchSortEnum sort, int page, JmAlbumOnlineSearchResp resp) {
        JmOnlineSearchHistory history = new JmOnlineSearchHistory();
        history.setName(name);
        history.setSort(sort.getSort());
        history.setPage(page);
        history.setTotal(resp.getTotal());
        history.setPageSize(resp.getPageSize());
        history.setResultCount(resp.getContent() == null ? 0 : resp.getContent().size());
        history.setItems(resp.getContent());
        jmOnlineSearchHistoryStore.save(history);
    }

    /**
     * 搜索历史列表(不含结果快照)
     */
    public List<JmOnlineSearchHistory> listSearchHistory() {
        return jmOnlineSearchHistoryStore.list();
    }

    /**
     * 搜索历史详情(含结果快照)，点历史记录时直接回显快照，不再请求JM
     * <p>
     * 快照里的"是否已入库"按当前jm_album的实际情况刷新，避免显示已经过期的状态
     */
    public JmOnlineSearchHistory getSearchHistory(Long id) {
        JmOnlineSearchHistory history = jmOnlineSearchHistoryStore.get(id);
        if (history == null || CollectionUtils.isEmpty(history.getItems())) {
            return history;
        }
        List<JmAlbumOnlineSearchResp.Item> items = history.getItems();
        Set<Long> localIds = jmcomicSqliteService.existsAlbumIds(items.stream()
                .map(e -> parseJmId(e.getId()))
                .filter(Objects::nonNull)
                .toList());
        items.forEach(item -> {
            Long jmId = parseJmId(item.getId());
            item.setExistsLocal(jmId != null && localIds.contains(jmId));
        });
        return history;
    }

    public void deleteSearchHistory(List<Long> ids) {
        jmOnlineSearchHistoryStore.delete(ids);
    }

    public void clearSearchHistory() {
        jmOnlineSearchHistoryStore.clear();
    }

    private JmAlbumOnlineSearchResp.Item toOnlineSearchItem(SearchResp.ContentItem item, Set<Long> localIds) {
        JmAlbumOnlineSearchResp.Item target = new JmAlbumOnlineSearchResp.Item();
        target.setId(item.getId());
        target.setName(item.getName());
        target.setAuthor(item.getAuthor());
        target.setCategory(Stream.of(
                        item.getCategory() != null ? item.getCategory().getTitle() : null,
                        item.getCategorySub() != null ? item.getCategorySub().getTitle() : null)
                .filter(StringUtils::isNotBlank).distinct().collect(Collectors.joining("/")));
        // 搜索结果里的image不是完整地址，这里按jmId拼封面地址
        Long jmId = parseJmId(item.getId());
        target.setCoverUrl(jmId == null ? null : buildCoverUrl(jmId, null));
        target.setUpdateAt(item.getUpdateAt());
        target.setUpdateTime(Objects.nonNull(item.getUpdateAt())
                ? DateTimeUtil.dateTimeFormat(new Date(item.getUpdateAt() * 1000), DateTimeUtil.PatternEnum.yyyyMMddHHmmss)
                : null);
        target.setExistsLocal(jmId != null && localIds.contains(jmId));
        return target;
    }

    private Long parseJmId(String id) {
        if (StringUtils.isBlank(id)) {
            return null;
        }
        try {
            return Long.parseLong(id.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * JM的total是字符串形态，解析失败按0处理
     */
    private long parseSearchTotal(String total) {
        if (StringUtils.isBlank(total)) {
            return 0L;
        }
        try {
            return Long.parseLong(total.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }


    /**
     * 根据章节id 查询章节详情(简体中文)
     * @param chapterId 章节id
     * @return 章节详情(含图片文件名清单)
     */
    public Chapter requestChapter(String chapterId)throws Exception{
        return requestChapter(chapterId, JmApiLanguage.DEFAULT);
    }

    /**
     * 根据章节id 查询章节详情
     * @param chapterId 章节id
     * @param language 接口语言，null=简体中文
     * @return 章节详情(含图片文件名清单)
     */
    public Chapter requestChapter(String chapterId, JmApiLanguage language)throws Exception{
        String url = "https://" + this.getJmApiDomain() + "/chapter";
        long ts = System.currentTimeMillis() / 1000;
        HttpHeaders headerParam = headerParam(ts);

        HashMap<String, Object> urlParam = new HashMap<>();
        urlParam.put("id", chapterId);
        withLanguage(urlParam, language);

        String s = buildUrlWithQuery(url, urlParam);
        // 网络超时按 jm.request.chapter.retry 重试；下载任务重试时也是从这里继续请求章节
        String body = withTimeoutRetry(Configs.getInt(ConfigKey.JM_REQUEST_CHAPTER_RETRY, 0),
                () -> executeGet(s, headerParam));
        JSONObject jsonObject = parseJmBody(body, "/chapter");
        String data = decryptData(ts, requireData(jsonObject, "/chapter"));
        return JSONObject.parseObject(data, Chapter.class);
    }

    /**
     * 查询章节的 scramble_id(简体中文)
     * @param chapterId 章节id
     * @return scramble_id，请求失败时返回兜底值
     */
    public long getScrambleId(long chapterId){
        return getScrambleId(chapterId, JmApiLanguage.DEFAULT);
    }

    /**
     * 查询章节的 scramble_id
     * <p>
     * 该接口是旧版阅读页的HTML模板地址，官方那一版的URL里没有 {@code lang}；这里同样带上，
     * 以保持「所有JM接口都能指定语言」的一致性（该页面只按 id 渲染模板，多一个参数不影响 {@code scramble_id} 的解析）。
     *
     * @param chapterId 章节id
     * @param language 接口语言，null=简体中文
     * @return scramble_id，请求失败时返回兜底值
     */
    public long getScrambleId(long chapterId, JmApiLanguage language){
        try {
            String url = "https://" + this.getJmApiDomain() + "/chapter_view_template";
            long ts = System.currentTimeMillis() / 1000;
            HttpHeaders httpHeaders = new HttpHeaders();
            String token = DigestUtils.md5Hex(ts + APP_TOKEN_SECRET_2);
            String tokenParam = ts + "," + APP_VERSION;
            httpHeaders.add("token",token);
            httpHeaders.add("tokenparam",tokenParam);
            httpHeaders.add("user-agent",USER_AGENT);

            HashMap<String, Object> urlParam = new HashMap<>();
            urlParam.put("id", chapterId);
            urlParam.put("v", ts);
            urlParam.put("mode", "vertical");
            urlParam.put("page", 0);
            urlParam.put("app_img_shunt", 1);
            urlParam.put("express", "off");
            withLanguage(urlParam, language);

            String s = buildUrlWithQuery(url, urlParam);
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(s))
                    .timeout(API_REQUEST_TIMEOUT)
                    .GET();
            applyHeaders(builder, httpHeaders);
            HttpResponse<String> httpResponse = API_HTTP_CLIENT.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return parseScrambleId(httpResponse.body());
        }catch (Exception e){
            log.error("getScrambleId 异常 cid:{}",chapterId,e);
            return 220_980;
        }

    }

    private long parseScrambleId(String body) {
        String[] parts = body.split("var scramble_id = ");
        String value = parts[1].split(";")[0].trim();
        return Long.parseLong(value);
    }

    public static String buildCoverUrl(Long jmId, String domain) {
        return "https://" + StrUtil.blankToDefault(domain, getJmImageDomain()) + "/media/albums/"+ jmId +".jpg";
    }
    public static String buildImgUrl(Long chapterId,String filename) {
        return "https://" + getJmImageDomain() + "/media/photos/"+ chapterId +"/"+ filename;
    }

    /**
     * 语言参数为null时回落到默认的简体中文
     */
    private static JmApiLanguage languageOrDefault(JmApiLanguage language) {
        return language == null ? JmApiLanguage.DEFAULT : language;
    }

    /**
     * 给JM接口的请求参数补上语言 {@code lang}。
     * <p>
     * 对齐Android工程 {@code core/protocol/ApiScheme.kt} 的 {@code ApiLanguage}：官方App会给每个GET请求
     * 自动补 {@code lang=TW|CN}，服务端据此返回中文文案的对应形态（简中 {@code 汉化} / 繁中 {@code 漢化}，
     * 以及本子名、标签、简介等）。本工程统一走简体中文，需要繁体时由调用方显式传入 {@code TW}。
     *
     * @param params   请求参数，直接在其上补 {@code lang}
     * @param language 接口语言，null=简体中文
     * @return 同一个参数Map，便于链式使用
     */
    static Map<String, Object> withLanguage(Map<String, Object> params, JmApiLanguage language) {
        params.put("lang", languageOrDefault(language).getCode());
        return params;
    }

    private HttpHeaders headerParam(long ts){
        HttpHeaders httpHeaders = new HttpHeaders();

        String token = DigestUtils.md5Hex(ts + APP_TOKEN_SECRET);
        String tokenParam = ts + "," + APP_VERSION;
        httpHeaders.add("token",token);
        httpHeaders.add("tokenparam",tokenParam);
        httpHeaders.add("user-agent",USER_AGENT);
        return httpHeaders;
    }

    private String decryptData(long ts, String encryptedData) throws Exception {
        byte[] encryptedBytes = Base64.decodeBase64(encryptedData);

        String keyStr = ts + APP_DATA_SECRET;
        String hexStr = DigestUtils.md5Hex(keyStr); // 将16字节的MD5哈希转换为32字符的十六进制字符串
        byte[] key = hexStr.getBytes(StandardCharsets.US_ASCII); // 转换为32字节的密钥

        // 创建AES密钥
        SecretKeySpec secretKey = new SecretKeySpec(key, "AES");

        // 初始化Cipher进行解密，使用ECB模式和PKCS5Padding（对应PKCS7）
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, secretKey);

        // 解密数据
        byte[] decryptedData = cipher.doFinal(encryptedBytes);

        // 去除PKCS7填充
//        int paddingLength = decryptedData[decryptedData.length - 1] & 0xFF;
//        byte[] decryptedWithoutPadding = new byte[decryptedData.length - paddingLength];
//        System.arraycopy(decryptedData, 0, decryptedWithoutPadding, 0, decryptedWithoutPadding.length);

        return new String(decryptedData, StandardCharsets.UTF_8);
    }


    public static void main(String[] args) {
//        test1();
//        test2();
//        test4();
//        test5();
        test6();
    }

    public static void test6(){
        JmcomicService jmcomicService = new JmcomicService();
        try {
            BaseResp<Album> albumBaseResp = jmcomicService.requestAlbum("1672854", null);
            System.out.println(albumBaseResp);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void test5(){
        JmcomicService jmcomicService = new JmcomicService();
        try {
            UserProfile userProfile = jmcomicService.login("1527188922", "***");
            System.out.println(userProfile);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void test1(){
        // 手动注册所有可用的 ImageIO 插件
        ImageIO.scanForPlugins();
        // 打印已注册的 WebP 读取器，用于确认
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("webp");
        while (readers.hasNext()) {
            ImageReader r = readers.next();
            Class<?> c = r.getClass();
            System.out.println("Reader: " + c.getName());
            System.out.println("加载自: " + c.getProtectionDomain()
                    .getCodeSource().getLocation());
        }
    }

    public static void test2(){
        try {
            Class<?> type = Class.forName(
                    "com.luciad.imageio.webp.WebPImageReaderSpi");

            System.out.println("加载来源："
                    + type.getProtectionDomain().getCodeSource());

            javax.imageio.spi.ImageReaderSpi spi =
                    (javax.imageio.spi.ImageReaderSpi)
                            type.getDeclaredConstructor().newInstance();

            javax.imageio.ImageReader reader = spi.createReaderInstance(null);
            try {
                System.out.println("Reader 创建成功：" + reader.getClass().getName());
            } finally {
                reader.dispose();
            }
        } catch (Throwable e) {
            // 仅用于诊断，也打印链接错误和初始化错误
            e.printStackTrace();
        }
    }


    public static void test4() {
        // 修改为下载的原始 WebP 文件路径
        File imageFile = new File(FileUtil.getAppTempDir() + File.separator + "00001.webp.tmp");
        ImageReader reader = null;

        try {
            log.info("环境：{} / {}", System.getProperty("os.name"), System.getProperty("os.arch"));

            if (!imageFile.isFile()) {
                throw new IOException("文件不存在：" + imageFile.getAbsolutePath());
            }
            log.info("文件大小：{}", imageFile.length());

            // 通过反射创建 SPI，绕过 IDEA 对该类的解析问题
            Class<?> type = Class.forName(
                    "com.luciad.imageio.webp.WebPImageReaderSpi");

            log.info("加载来源：{}", type.getProtectionDomain().getCodeSource());

            ImageReaderSpi spi = (ImageReaderSpi)
                    type.getDeclaredConstructor().newInstance();

            reader = spi.createReaderInstance(null);

            try (InputStream raw = Files.newInputStream(imageFile.toPath());
                 ImageInputStream input = ImageIO.createImageInputStream(raw)) {

                if (input == null) {
                    throw new IOException("无法创建图片输入流");
                }

                log.info("canDecodeInput={}", spi.canDecodeInput(input));
                input.seek(0);

                reader.setInput(input);
                BufferedImage image = reader.read(0);

                if (image == null) {
                    throw new IOException("Reader 解码返回了 null");
                }

                log.info("解码成功：{} × {}", image.getWidth(), image.getHeight());
            }
        } catch (Throwable e) {
            // 仅用于诊断，保留原生库加载等错误的完整堆栈
            log.error(e.getMessage(), e);
        } finally {
            if (reader != null) {
                reader.dispose();
            }
        }
    }

}
