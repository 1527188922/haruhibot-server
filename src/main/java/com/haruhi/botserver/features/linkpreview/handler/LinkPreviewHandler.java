package com.haruhi.botserver.features.linkpreview.handler;

import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.configuration.metadata.ConfigKey;

import cn.hutool.core.io.unit.DataSizeUtil;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.features.torrent.client.model.whatslink.AnalysisMagnetLinkResp;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.SendMsgResp;
import com.haruhi.botserver.integration.onebot.model.Sender;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.shared.context.EventContext;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import com.haruhi.botserver.shared.util.IdUtil;
import com.haruhi.botserver.shared.util.ImageUtil;
import com.haruhi.botserver.shared.util.LinkUtil;
import com.haruhi.botserver.shared.util.StringUtil;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
@Slf4j
public class LinkPreviewHandler implements IAllMessageHandler {

    private static final long FORWARD_SEND_TIMEOUT_MILLIS = 30_000L;
    private static final Duration IMAGE_DOWNLOAD_TIMEOUT = Duration.ofSeconds(10);
    private static final int IMAGE_DOWNLOAD_MAX_BYTES = 20 * 1024 * 1024;
    private static final Set<String> IMAGE_SUFFIXES = Set.of("jpg", "jpeg", "png", "gif", "webp", "bmp");

    private final WebResourceConfig webResourceConfig;

    public LinkPreviewHandler(WebResourceConfig webResourceConfig) {
        this.webResourceConfig = webResourceConfig;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_210.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_210.getName();
    }


    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return LinkUtil.isValidMagnetLink(message.getText(-1));
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        String link = StringUtil.stripInvisible(message.getText(-1));
        handle(bot, message, link);
        return true;
    }

    private void handle(Bot bot, Message message, String link) {
        AnalysisMagnetLinkResp resp = request(link);
        if(resp == null || resp.getCount() == null || resp.getCount() == 0){
            send(bot, message, MessageHolder.instanceText("磁力未解析出结果\n"+link));
            return;
        }
        if(StringUtils.isNotBlank(resp.getError())){
            send(bot, message, MessageHolder.instanceText("磁力解析异常\n"+resp.getError()));
            return;
        }
        List<String> urls = collectScreenshotUrls(resp);
        Map<String, String> imagePaths = processImages(urls, message.isGroupMsg());
        List<MessageHolder> holders = new ArrayList<>(MessageHolder.instanceText(formatterResp(resp)));
        for (String url : urls) {
            String imagePath = imagePaths.get(url);
            if (imagePath != null) {
                holders.add(MessageHolder.instanceImage(imagePath));
            }
        }
        send(bot, message, holders);
    }

    private void send(Bot bot, Message message, List<MessageHolder> holders) {
        if (message.isGroupMsg()) {
            ForwardMsgItem item = ForwardMsgItem.instance(message.getUserId(), resolveNickname(bot, message),
                    holders);
            SyncResponse<SendMsgResp> response = bot.sendSyncForwardMessage(message.getUserId(), message.getGroupId(),
                    message.getMessageType(), Collections.singletonList(item), FORWARD_SEND_TIMEOUT_MILLIS);
            if (response != null && response.isSuccess()) {
                return;
            }
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    MessageHolder.instanceText("预览图被风控，请私发磁力"));
            return;
        }
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), holders);
    }

    private String resolveNickname(Bot bot, Message message) {
        Sender sender = message.getSender();
        if (sender != null) {
            String name = StringUtils.defaultIfBlank(sender.getCard(), sender.getNickname());
            if (StringUtils.isNotBlank(name)) {
                return name;
            }
        }
        return bot.getBotName();
    }

    private String formatterResp(AnalysisMagnetLinkResp resp){
        StringBuilder stringBuilder = new StringBuilder();

        stringBuilder.append(resp.getName()).append("\n")
                .append("类型：").append(resp.getFileType()).append("\n")
                .append("文件数量：").append(resp.getCount());
        if(resp.getSize() != null){
            String size = DataSizeUtil.format(resp.getSize());
            stringBuilder.append("\n").append("总大小：").append(size);
        }
        return stringBuilder.toString();
    }

    /**
     * 提取预览图地址，按出现顺序去重并过滤空白
     */
    private List<String> collectScreenshotUrls(AnalysisMagnetLinkResp resp) {
        if (CollectionUtils.isEmpty(resp.getScreenshots())) {
            return Collections.emptyList();
        }
        Set<String> urls = new LinkedHashSet<>();
        for (AnalysisMagnetLinkResp.Screenshots screenshot : resp.getScreenshots()) {
            if (screenshot != null && StringUtils.isNotBlank(screenshot.getScreenshot())) {
                urls.add(screenshot.getScreenshot());
            }
        }
        return new ArrayList<>(urls);
    }

    /**
     * 并发下载并处理全部预览图（每个 url 一个虚拟线程，不限制并发）；
     * 群聊做高斯模糊，私聊保留下载的原图，所有图片统一改哈希；处理失败的 url 不放入结果，后续跳过该图
     */
    private Map<String, String> processImages(List<String> urls, boolean blur) {
        if (urls.isEmpty()) {
            return Collections.emptyMap();
        }
        File dir = FileUtil.mkdirs(FileUtil.getLinkPreviewTempDir());
        Map<String, String> imagePaths = new ConcurrentHashMap<>();
        List<Callable<Void>> tasks = new ArrayList<>(urls.size());
        for (String url : urls) {
            tasks.add(() -> {
                File file = processImage(url, dir, blur);
                if (file != null) {
                    imagePaths.put(url, buildImageSendPath(file));
                }
                return null;
            });
        }
        try (ExecutorService executor = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor())) {
            executor.invokeAll(tasks);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return imagePaths;
    }

    /**
     * 下载单张预览图：群聊模糊后以 jpg 落盘，私聊保留下载的原图；
     * 无论是否模糊，最终都通过 {@link ImageUtil#randomizeImageFile} 改哈希后再发送；
     * 任一步骤失败返回 null，不中断整条消息
     */
    private File processImage(String url, File dir, boolean blur) {
        File rawFile = new File(dir, "raw-" + IdUtil.uuid() + ".tmp");
        File processedFile = rawFile;
        String suffix = resolveSuffix(url);
        try {
            downloadImage(url, rawFile);
            if (blur) {
                BufferedImage source = ImageIO.read(rawFile);
                if (source == null) {
                    throw new IOException("图片解码失败：" + url);
                }
                BufferedImage blurred = ImageUtil.gaussianBlur(source,
                        Configs.getDouble(ConfigKey.URL_CONF_WHATS_LINK_BLUR_SIGMA));
                processedFile = new File(dir, "blur-" + IdUtil.uuid() + ".jpg");
                if (!ImageIO.write(blurred, "jpg", processedFile)) {
                    throw new IOException("图片编码失败：" + processedFile.getAbsolutePath());
                }
                suffix = ".jpg";
            }
            File target = new File(dir, "linkpreview-" + IdUtil.uuid() + suffix);
            if (!ImageUtil.randomizeImageFile(processedFile.toPath(), target.toPath())) {
                // 格式不支持改哈希（如 webp）时降级直接使用原文件，不丢图
                Files.move(processedFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return target;
        } catch (Exception e) {
            log.warn("磁力预览图处理失败 url:{} blur:{}", url, blur, e);
            return null;
        } finally {
            FileUtil.deleteFile(rawFile);
            FileUtil.deleteFile(processedFile);
        }
    }

    /**
     * 流式下载图片到指定文件，边下载边写入并校验大小上限
     */
    private void downloadImage(String url, File target) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(IMAGE_DOWNLOAD_TIMEOUT)
                .header("User-Agent", HttpClientUtil.USER_AGENT)
                .GET()
                .build();
        HttpResponse<InputStream> response;
        try {
            response = HttpClientUtil.sendInputStream(request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("下载图片被中断：" + url, e);
        }
        if (response.statusCode() != 200) {
            try (InputStream ignored = response.body()) {
                throw new IOException("图片下载失败 status=" + response.statusCode() + " url=" + url);
            }
        }
        long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
        long written;
        try (InputStream in = response.body()) {
            written = FileUtil.writeToFile(in, target, IMAGE_DOWNLOAD_MAX_BYTES, contentLength, null);
        }
        if (written <= 0) {
            throw new IOException("图片下载失败，内容为空 url=" + url);
        }
    }

    /**
     * 同机部署走 file:// 本地路径，跨机走本服务对外 http 地址
     */
    private String buildImageSendPath(File file) {
        if (Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)) {
            return "file://" + file.getAbsolutePath();
        }
        return webResourceConfig.webHomePath() + "/" + FileUtil.DIR_APP_TEMP + "/" + FileUtil.DIR_LINK_PREVIEW
                + "/" + file.getName();
    }

    /**
     * 从 url 路径推断图片后缀，无法识别时默认 jpg
     */
    private String resolveSuffix(String url) {
        try {
            String path = URI.create(url).getPath();
            if (path != null) {
                int dot = path.lastIndexOf('.');
                if (dot >= 0 && dot < path.length() - 1) {
                    String suffix = path.substring(dot + 1).toLowerCase(Locale.ROOT);
                    if (IMAGE_SUFFIXES.contains(suffix)) {
                        return "." + suffix;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return ".jpg";
    }

    private AnalysisMagnetLinkResp request(String link){
        HashMap<String, Object> urlParam = new HashMap<>();
        urlParam.put("url",link);
        String s = HttpClientUtil.buildUrlWithQuery(Configs.getStr(ConfigKey.URL_CONF_WHATS_LINK), urlParam);
        try {
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(s))
                    .timeout(Duration.ofMillis(6000))
                    .header("User-Agent", HttpClientUtil.USER_AGENT)
                    .GET()
                    .build();
            return JSONObject.parseObject(HttpClientUtil.sendString(httpRequest).body(), AnalysisMagnetLinkResp.class);
        }catch (Exception e){
            log.error("预览磁力异常 {}",link,e);
            return null;
        }
    }

}
