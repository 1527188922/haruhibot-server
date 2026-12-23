package com.haruhi.botserver.features.xparse.handler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.xparse.model.TweetMedia;
import com.haruhi.botserver.features.xparse.model.TweetMediaType;
import com.haruhi.botserver.features.xparse.model.TweetParseResult;
import com.haruhi.botserver.features.xparse.service.TweetMediaService;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.Sender;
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
 * x/twitter 推文链接解析
 * <p>
 * 群聊：解析出 1 条内容直接发送，多于 1 条用合并转发（uin 为触发解析的用户QQ）；
 * 私聊：文本与图片合并成一条消息发送，视频单独逐个发送
 */
@Component
public class TwitterParseHandler implements IAllMessageHandler {

    /**
     * 与 twitter_pic 的 LINK_PATTERN 一致（x.com/twitter.com、www/mobile、i/web/status/{id}），
     * 额外带上链接后的 query/fragment 参数；完整链接原样交给解析站点提供者处理，
     * 同时捕获推文ID用于快速失败锁
     */
    private static final Pattern X_LINK_PATTERN = Pattern.compile(
            "(?i)(?<![\\w./-])https?://(?:(?:www|mobile)\\.)?(?:x\\.com|twitter\\.com)/(?:[A-Za-z0-9_]+|i/web)/status/(\\d+)(?![\\w])(?:[?#][A-Za-z0-9\\-._~%&=+/#?]*)?");

    private final TweetParseProviderFactory providerFactory;
    private final TweetMediaService mediaService;
    private final WebResourceConfig webResourceConfig;

    public TwitterParseHandler(TweetParseProviderFactory providerFactory,
                               TweetMediaService mediaService,
                               WebResourceConfig webResourceConfig) {
        this.providerFactory = providerFactory;
        this.mediaService = mediaService;
        this.webResourceConfig = webResourceConfig;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_220.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_220.getName();
    }

    /**
     * 前置准入条件：纯判定，无副作用
     */
    @Override
    public boolean support(Message message) {
        String text = message.getText(-1);
        return StringUtils.isNotBlank(text) && X_LINK_PATTERN.matcher(text).find();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        List<TweetLink> links = extractTweetLinks(message.getText(-1));
        if (links.isEmpty()) {
            return false;
        }
        mediaService.cleanExpiredTempDirs();
        TweetParseProvider provider = providerFactory.getActiveProvider();
        for (TweetLink link : links) {
            String lockKey = LockKeys.xTweetParse(link.tweetId());
            KeyedGate.run(lockKey, "x推文解析-" + link.tweetId(),
                    () -> bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                            MessageHolder.instanceText("该推文正在解析中，请稍后再试")),
                    () -> handleTweet(bot, message, provider, link.url()));
        }
        return true;
    }

    /**
     * 提取消息中的完整推文链接（含 query/fragment）及推文ID，按推文ID保序去重
     */
    private List<TweetLink> extractTweetLinks(String text) {
        if (StringUtils.isBlank(text)) {
            return Collections.emptyList();
        }
        Map<String, TweetLink> linkMap = new LinkedHashMap<>();
        Matcher matcher = X_LINK_PATTERN.matcher(text);
        while (matcher.find()) {
            String tweetId = matcher.group(1);
            linkMap.putIfAbsent(tweetId, new TweetLink(tweetId, matcher.group()));
        }
        return new ArrayList<>(linkMap.values());
    }

    private void handleTweet(Bot bot, Message message, TweetParseProvider provider, String tweetUrl) {
        try {
            TweetParseResult result = provider.parse(tweetUrl);
            logParseResult(result);
            if (result.isEmpty()) {
                DbLog.warn(BusinessModuleEnum.X_PARSE, "x推文未解析出任何内容 url:{}", tweetUrl);
                sendFail(bot, message);
                return;
            }
            Path workDir = Paths.get(FileUtil.getXparseTempDir(), IdUtil.uuid());
            Files.createDirectories(workDir);
            List<TweetContent> contents = new ArrayList<>();
            if (StringUtils.isNotBlank(result.text())) {
                contents.add(TweetContent.ofText(result.text()));
            }
            int failed = 0;
            int index = 0;
            for (TweetMedia media : result.medias()) {
                index++;
                File file = mediaService.download(provider, media, workDir, index);
                if (file == null) {
                    failed++;
                    continue;
                }
                contents.add(TweetContent.ofMedia(media.type(), file));
            }
            if (contents.isEmpty()) {
                sendFail(bot, message);
                return;
            }
            sendContents(bot, message, contents);
            if (failed > 0) {
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText("有 " + failed + " 个媒体下载或处理失败，请重试"));
            }
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.X_PARSE, "解析x推文失败 url:{}", tweetUrl, e);
            sendFail(bot, message);
        }
    }

    /**
     * 解析结果写入 dblog（含 JWT 解出的原始媒体地址，仅用于排查，不用于下载）
     */
    private void logParseResult(TweetParseResult result) {
        StringBuilder mediaLog = new StringBuilder();
        for (TweetMedia media : result.medias()) {
            mediaLog.append("\n  type=").append(media.type())
                    .append(" url=").append(media.sourceUrl())
                    .append(" filename=").append(media.filename());
        }
        String text = StringUtils.abbreviate(StringUtils.defaultString(result.text()), 200);
        DbLog.info(BusinessModuleEnum.X_PARSE, "x推文解析成功 url:{} text:{} medias:{}{}",
                result.url(), text, result.medias().size(), mediaLog);
    }

    private void sendFail(Bot bot, Message message) {
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                MessageHolder.instanceText("x推文解析失败，请稍后重试"));
    }

    private void sendContents(Bot bot, Message message, List<TweetContent> contents) {
        if (message.isPrivateMsg()) {
            sendPrivate(bot, message, contents);
        } else {
            sendGroup(bot, message, contents);
        }
    }

    /**
     * 私聊：文本+图片合并成一条消息，视频单独逐个发送
     */
    private void sendPrivate(Bot bot, Message message, List<TweetContent> contents) {
        List<MessageHolder> textAndImages = new ArrayList<>();
        List<TweetContent> videos = new ArrayList<>();
        for (TweetContent content : contents) {
            if (content.mediaType() == TweetMediaType.VIDEO) {
                videos.add(content);
            } else {
                textAndImages.addAll(toMessageHolders(content));
            }
        }
        if (!textAndImages.isEmpty()) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), textAndImages);
        }
        for (TweetContent video : videos) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    toMessageHolders(video));
        }
    }

    /**
     * 群聊：1 条内容直接发，多于 1 条合并转发（uin 为触发解析的用户QQ）
     */
    private void sendGroup(Bot bot, Message message, List<TweetContent> contents) {
        if (contents.size() == 1) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    toMessageHolders(contents.get(0)));
            return;
        }
        Long uin = message.getUserId();
        String nickname = resolveNickname(bot, message);
        List<ForwardMsgItem> forwardItems = new ArrayList<>(contents.size());
        for (TweetContent content : contents) {
            forwardItems.add(ForwardMsgItem.instance(uin, nickname, toMessageHolders(content)));
        }
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardItems);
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

    private List<MessageHolder> toMessageHolders(TweetContent content) {
        if (content.text() != null) {
            return MessageHolder.instanceText(content.text());
        }
        String mediaPath = buildMediaPath(content.file());
        if (content.mediaType() == TweetMediaType.IMAGE) {
            return Collections.singletonList(MessageHolder.instanceImage(mediaPath));
        }
        return Collections.singletonList(MessageHolder.instanceVideo(mediaPath));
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
     * 消息中提取出的推文链接
     */
    private record TweetLink(String tweetId, String url) {
    }

    /**
     * 发送内容项：文本或已落盘的图片/视频
     */
    private record TweetContent(String text, TweetMediaType mediaType, File file) {

        static TweetContent ofText(String text) {
            return new TweetContent(text, null, null);
        }

        static TweetContent ofMedia(TweetMediaType mediaType, File file) {
            return new TweetContent(null, mediaType, file);
        }
    }
}
