package com.haruhi.botserver.features.imagesearch.handler;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.imagesearch.client.PicImageSearchFactory;
import com.haruhi.botserver.features.imagesearch.client.SearchInput;
import com.haruhi.botserver.features.imagesearch.client.SearchItem;
import com.haruhi.botserver.features.imagesearch.client.SearchResponse;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.SendMsgResp;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.shared.context.EventContext;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import com.haruhi.botserver.shared.util.IdUtil;
import com.haruhi.botserver.shared.util.ImageUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.text.DecimalFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * avscan 识图提供者：按番号展示相似度与预览图
 */
@Component
@Slf4j
public class AvscanImageSearchProvider implements ImageSearchProvider {

    private static final String BASE_URL = "https://www.avscan.cc";
    private static final DecimalFormat SIMILARITY_FORMAT = new DecimalFormat("0.00");
    private static final long FORWARD_SEND_TIMEOUT_MILLIS = 30_000L;
    /**
     * 群聊预览图高斯模糊强度（标准差，单位像素），越大越模糊；调整模糊程度直接改这里
     */
    private static final double GROUP_IMAGE_BLUR_SIGMA = 12.0;
    private static final Duration IMAGE_DOWNLOAD_TIMEOUT = Duration.ofSeconds(10);
    private static final int IMAGE_DOWNLOAD_MAX_BYTES = 20 * 1024 * 1024;

    private final PicImageSearchFactory picImageSearchFactory;
    private final WebResourceConfig webResourceConfig;

    public AvscanImageSearchProvider(PicImageSearchFactory picImageSearchFactory, WebResourceConfig webResourceConfig) {
        this.picImageSearchFactory = picImageSearchFactory;
        this.webResourceConfig = webResourceConfig;
    }

    @Override
    public ImageSearchProviderType type() {
        return ImageSearchProviderType.AVSCAN;
    }

    @Override
    public void search(Bot bot, Message message, Message replyMessage, String imageUrl) {
        SearchResponse searchResponse = picImageSearchFactory.avscan().search(SearchInput.byUrl(imageUrl));
        List<SearchItem> results = searchResponse.getRaw();
        if (CollectionUtils.isEmpty(results)) {
            log.info("avscan：未搜索到结果");
//            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
//                    MessageHolder.instanceText("avscan：未搜索到结果"));
            return;
        }
        boolean blurGroupImages = message.isGroupMsg()
                && Configs.getBool(ConfigKey.SEARCH_IMG_AVSCAN_GROUP_BLUR_ENABLED);
        Map<String, String> blurredUrls = blurGroupImages ? blurImages(results) : Collections.emptyMap();
        List<ForwardMsgItem> forwardMsgs = new ArrayList<>();
        for (SearchItem result : results) {
            forwardMsgs.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                    resultToMessageHolders(result, blurredUrls)));
        }
        SyncResponse<SendMsgResp> response = bot.sendSyncForwardMessage(message.getUserId(), message.getGroupId(),
                message.getMessageType(), forwardMsgs, FORWARD_SEND_TIMEOUT_MILLIS);
        if (response != null && response.isSuccess()) {
            return;
        }
        if (message.isPrivateMsg()) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    fallbackToLinkMessageHolders(results));
            return;
        }
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                MessageHolder.instanceText("AV Scan：消息风控发送失败，请加好友私聊搜图"));
    }

    private List<MessageHolder> resultToMessageHolders(SearchItem result, Map<String, String> blurredUrls) {
        List<MessageHolder> messageHolders = new ArrayList<>();
        messageHolders.addAll(MessageHolder.instanceText(resultToText(result)));
        for (String thumb : resultToThumbs(result)) {
            messageHolders.add(MessageHolder.instanceImage(blurredUrls.getOrDefault(thumb, thumb)));
        }
        return messageHolders;
    }

    /**
     * 并发下载并模糊处理全部预览图（每个预览图一个虚拟线程，不限制并发）；
     * 相同 url 只处理一次，处理失败的 url 不放入结果 map，后续降级使用原图 url
     */
    private Map<String, String> blurImages(List<SearchItem> results) {
        Set<String> uniqueThumbs = new LinkedHashSet<>();
        for (SearchItem result : results) {
            uniqueThumbs.addAll(resultToThumbs(result));
        }
        if (uniqueThumbs.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> blurredUrls = new ConcurrentHashMap<>();
        List<Callable<Void>> tasks = new ArrayList<>(uniqueThumbs.size());
        for (String thumb : uniqueThumbs) {
            tasks.add(() -> {
                blurredUrls.put(thumb, blurAndSaveImage(thumb));
                return null;
            });
        }
        try (ExecutorService executor = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor())) {
            executor.invokeAll(tasks);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return blurredUrls;
    }

    /**
     * 下载原图并做高斯模糊，写入本地临时文件后返回可直接发给 napcat 的路径；
     * 任一步骤失败时降级返回原图 url，不中断整条合并转发消息
     */
    private String blurAndSaveImage(String url) {
        try {
            BufferedImage source = downloadImage(url);
            BufferedImage blurred = ImageUtil.gaussianBlur(source, GROUP_IMAGE_BLUR_SIGMA);
            File dir = FileUtil.mkdirs(FileUtil.getAvscanTempDir());
            File file = new File(dir, "avscan-" + IdUtil.uuid() + ".jpg");
            if (!ImageIO.write(blurred, "jpg", file)) {
                throw new IOException("图片编码失败：" + file.getAbsolutePath());
            }
            return buildImageSendPath(file);
        } catch (Exception e) {
            log.warn("avscan 群聊预览图高斯模糊失败，降级使用原图 url:{}", url, e);
            return url;
        }
    }

    /**
     * 流式下载图片到临时文件，边下载边写入并校验大小上限，下载完成后再解码
     */
    private BufferedImage downloadImage(String url) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(IMAGE_DOWNLOAD_TIMEOUT)
                .header("User-Agent", HttpClientUtil.USER_AGENT)
                .header("Referer", BASE_URL + "/")
                .GET()
                .build();
        File rawFile = new File(FileUtil.mkdirs(FileUtil.getAvscanTempDir()), "raw-" + IdUtil.uuid() + ".tmp");
        try {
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
                written = FileUtil.writeToFile(in, rawFile, IMAGE_DOWNLOAD_MAX_BYTES, contentLength, null);
            }
            if (written <= 0) {
                throw new IOException("图片下载失败，内容为空 url=" + url);
            }
            BufferedImage image = ImageIO.read(rawFile);
            if (image == null) {
                throw new IOException("图片解码失败：" + url);
            }
            return image;
        } finally {
            FileUtil.deleteFile(rawFile);
        }
    }

    /**
     * 同机部署走 file:// 本地路径，跨机走本服务对外 http 地址
     */
    private String buildImageSendPath(File file) {
        if (Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)) {
            return "file://" + file.getAbsolutePath();
        }
        return webResourceConfig.webHomePath() + "/" + FileUtil.DIR_APP_TEMP + "/" + FileUtil.DIR_AVSCAN
                + "/" + file.getName();
    }

    /**
     * 合并转发失败时的私聊兜底：不发图片，改为发送文本+图片链接
     */
    private List<MessageHolder> fallbackToLinkMessageHolders(List<SearchItem> results) {
        StringBuilder text = new StringBuilder();
        for (SearchItem result : results) {
            if (text.length() > 0) {
                text.append("\n\n");
            }
            text.append(resultToText(result));
            for (String thumb : resultToThumbs(result)) {
                text.append("\n图片链接：").append(thumb);
            }
        }
        return MessageHolder.instanceText(text.toString());
    }

    private String resultToText(SearchItem result) {
        return "番号：" + result.getTitle() + "\n"
                + "相似度：" + SIMILARITY_FORMAT.format(result.getSimilarity()) + "%";
    }

    private List<String> resultToThumbs(SearchItem result) {
        List<String> thumbs = new ArrayList<>();
        Object framesObj = result.getExtra().get("frames");
        if (framesObj instanceof JSONArray frames) {
            for (Object obj : frames) {
                JSONObject frame = (JSONObject) obj;
                String thumb = fullThumbUrl(frame.getString("thumb"));
                if (StringUtils.isNotBlank(thumb)) {
                    thumbs.add(thumb);
                }
            }
        }
        return thumbs;
    }

    private String fullThumbUrl(String thumb) {
        if (StringUtils.isBlank(thumb)) {
            return "";
        }
        if (thumb.startsWith("http://") || thumb.startsWith("https://")) {
            return thumb;
        }
        if (thumb.startsWith("//")) {
            return "https:" + thumb;
        }
        return BASE_URL + (thumb.startsWith("/") ? thumb : "/" + thumb);
    }
}
