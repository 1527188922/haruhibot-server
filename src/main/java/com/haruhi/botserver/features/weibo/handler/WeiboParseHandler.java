package com.haruhi.botserver.features.weibo.handler;

import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.weibo.model.WeiboMedia;
import com.haruhi.botserver.features.weibo.model.WeiboMediaType;
import com.haruhi.botserver.features.weibo.model.WeiboParseException;
import com.haruhi.botserver.features.weibo.model.WeiboParseResult;
import com.haruhi.botserver.features.weibo.service.WeiboApiService;
import com.haruhi.botserver.features.weibo.service.WeiboMediaService;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.IdUtil;
import com.haruhi.botserver.shared.util.LockKeys;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微博动态解析（图文/视频）
 * <p>
 * 触发：普通文本消息中的微博链接，或QQ小程序卡片（json消息段）中的微博链接。
 * 同一微博id解析中再次触发时通过 {@link KeyedGate} 快速失败并提示稍后再试。
 * 群聊与私聊统一把文本和全部图片合并成一条消息发送，视频逐个单独发送。
 */
@Component
public class WeiboParseHandler implements IAllMessageHandler {

    /**
     * 匹配微博链接，捕获数字id或mblogid：
     * weibo.com/{uid}/{id}、weibo.com/status/{id}、m.weibo.cn/detail/{id} 等
     */
    private static final Pattern WEIBO_LINK_PATTERN = Pattern.compile(
            "(?i)(?<![\\w./-])https?://(?:(?:www|m)\\.)?weibo\\.(?:com|cn)/(?:(?:status|detail)/|\\d+/)([A-Za-z0-9]{5,})(?![\\w])(?:[?#][A-Za-z0-9\\-._~%&=+/#?]*)?");

    private final WeiboApiService apiService;
    private final WeiboMediaService mediaService;
    private final WebResourceConfig webResourceConfig;

    public WeiboParseHandler(WeiboApiService apiService,
                             WeiboMediaService mediaService,
                             WebResourceConfig webResourceConfig) {
        this.apiService = apiService;
        this.mediaService = mediaService;
        this.webResourceConfig = webResourceConfig;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_215.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_215.getName();
    }

    /**
     * 前置准入条件：纯判定，无副作用
     */
    @Override
    public boolean support(Message message) {
        return !extractLinks(message).isEmpty();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        List<WeiboLink> links = extractLinks(message);
        if (links.isEmpty()) {
            return false;
        }
        mediaService.cleanExpiredTempDirs();
        for (WeiboLink link : links) {
            String lockKey = LockKeys.weiboParse(link.id());
            KeyedGate.run(lockKey, "微博解析-" + link.id(),
                    () -> bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                            MessageHolder.instanceText("该微博正在解析中，请稍后再试")),
                    () -> handle(bot, message, link));
        }
        return true;
    }

    /**
     * 从文本段与json卡片段中提取微博链接，按id保序去重
     */
    private List<WeiboLink> extractLinks(Message message) {
        Map<String, WeiboLink> linkMap = new LinkedHashMap<>();
        extractFromText(message.getText(-1), linkMap);
        if (message.isJsonMsg()) {
            for (String json : message.getJsons()) {
                if (StringUtils.isNotBlank(json)) {
                    extractFromText(json, linkMap);
                }
            }
        }
        return new ArrayList<>(linkMap.values());
    }

    private void extractFromText(String text, Map<String, WeiboLink> linkMap) {
        if (StringUtils.isBlank(text)) {
            return;
        }
        // 卡片json里的链接是 \/ 转义形式，CQ码字符串里还有 &amp; / &#44; 转义
        String normalized = text.replace("\\/", "/")
                .replace("&amp;", "&")
                .replace("&#44;", ",");
        Matcher matcher = WEIBO_LINK_PATTERN.matcher(normalized);
        while (matcher.find()) {
            String id = matcher.group(1);
            linkMap.putIfAbsent(id, new WeiboLink(id, matcher.group()));
        }
    }

    private void handle(Bot bot, Message message, WeiboLink link) {
        try {
            WeiboParseResult result = apiService.fetch(link.id(), link.url());
            logParseResult(result);
            if (result.isEmpty()) {
                DbLog.warn(BusinessModuleEnum.WEIBO_PARSE, "微博未解析出任何内容 url:{}", link.url());
                sendFail(bot, message, null);
                return;
            }
            Path workDir = Paths.get(FileUtil.getWeiboTempDir(), IdUtil.uuid());
            Files.createDirectories(workDir);
            List<MessageHolder> textAndImages = new ArrayList<>();
            if (StringUtils.isNotBlank(result.text())) {
                textAndImages.addAll(MessageHolder.instanceText(result.text()));
            }
            List<File> videos = new ArrayList<>();
            int failed = 0;
            int index = 0;
            for (WeiboMedia media : result.medias()) {
                index++;
                File file = mediaService.download(media, workDir, index);
                if (file == null) {
                    failed++;
                    continue;
                }
                if (media.type() == WeiboMediaType.IMAGE) {
                    textAndImages.add(MessageHolder.instanceImage(buildMediaPath(file)));
                } else {
                    videos.add(file);
                }
            }
            if (textAndImages.isEmpty() && videos.isEmpty()) {
                sendFail(bot, message, null);
                return;
            }
            if (failed > 0) {
                DbLog.warn(BusinessModuleEnum.WEIBO_PARSE, "微博有{}个媒体下载失败 url:{}", failed, link.url());
            }
            if (!textAndImages.isEmpty()) {
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), textAndImages);
            }
            for (File video : videos) {
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        Collections.singletonList(MessageHolder.instanceVideo(buildMediaPath(video))));
            }
        } catch (WeiboParseException e) {
            DbLog.warn(BusinessModuleEnum.WEIBO_PARSE, "解析微博失败 url:{} msg:{}", link.url(), e.getMessage());
            sendFail(bot, message, e.getMessage());
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.WEIBO_PARSE, "解析微博异常 url:{}", link.url(), e);
            sendFail(bot, message, null);
        }
    }

    /**
     * 解析结果写入 dblog（含选中的媒体地址，仅用于排查）
     */
    private void logParseResult(WeiboParseResult result) {
        StringBuilder mediaLog = new StringBuilder();
        for (WeiboMedia media : result.medias()) {
            mediaLog.append("\n  type=").append(media.type())
                    .append(" url=").append(media.url())
                    .append(" filename=").append(media.filename());
        }
        String text = StringUtils.abbreviate(StringUtils.defaultString(result.text()), 200);
        DbLog.info(BusinessModuleEnum.WEIBO_PARSE, "微博解析成功 url:{} text:{} medias:{}{}",
                result.url(), text, result.medias().size(), mediaLog);
    }

    private void sendFail(Bot bot, Message message, String reason) {
        String text = StringUtils.isBlank(reason) ? "微博解析失败，请稍后重试" : "微博解析失败：" + reason;
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                MessageHolder.instanceText(text));
    }

    /**
     * 本地媒体文件转成 QQ 可读取的路径：同机用 file://，不同机用对外HTTP地址
     */
    private String buildMediaPath(File file) {
        if (Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)) {
            return "file://" + file.getAbsolutePath();
        }
        String tempDir = new File(FileUtil.getAppTempDir()).getAbsolutePath();
        String relative = file.getAbsolutePath().substring(tempDir.length()).replace('\\', '/');
        return webResourceConfig.webHomePath() + "/" + FileUtil.DIR_APP_TEMP + relative;
    }

    /**
     * 消息中提取出的微博链接
     */
    private record WeiboLink(String id, String url) {
    }
}
