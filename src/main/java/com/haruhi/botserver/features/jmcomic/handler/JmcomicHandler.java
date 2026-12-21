package com.haruhi.botserver.features.jmcomic.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.text.StrFormatter;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.MessageTypeEnum;
import com.haruhi.botserver.shared.model.BaseResp;
import com.haruhi.botserver.features.jmcomic.client.model.Album;
import com.haruhi.botserver.features.jmcomic.client.model.SearchResp;
import com.haruhi.botserver.features.jmcomic.model.JmSearchSortEnum;
import com.haruhi.botserver.integration.onebot.model.DownloadFileResp;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.features.jmcomic.service.JmcomicService;
import com.haruhi.botserver.features.jmcomic.util.JmFailMessages;
import com.haruhi.botserver.shared.util.*;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.infrastructure.image.HtmlToImageUtils;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.nodes.Entities;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@Slf4j
public class JmcomicHandler implements IAllMessageHandler {

    @Override
    public int weight() {
        return HandlerWeightEnum.W_570.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_570.getName();
    }

    @Autowired
    private JmcomicService jmcomicService;
    @Autowired
    private WebResourceConfig webResourceConfig;

    private static final String SEARCH_RESULT_TEMPLATE = "jmcomic-search-result.html";
    private static final String SEARCH_RESULT_IMAGE_DIR = "search-result";
    private static final String CMD_PREFIX = "jm|/jm|禁漫";

    /**
     * 下载形态：本子号 + 可选模式。模式既可以贴着号写（123zip），也可以用空白隔开（123 zip）。
     * <p>
     * 不匹配这一形态的整段文本一律当搜索词，于是 {@code jmqwe asd} 会按 {@code qwe asd} 搜索。
     */
    private static final Pattern DOWNLOAD_ARG = Pattern.compile("^(\\d+)(?:\\s*(zip|pdf))?$", Pattern.CASE_INSENSITIVE);

    private static final CommandSpec CMD_SPEC = CommandSpec.aliases(CMD_PREFIX)
            // 剩余文本整体作为一个参数：搜索词本身可能带空格（"jmqwe asd"），按空白切分会切成两段，
            // 第二段再过 zip/pdf 校验必然失败，整条命令就被打成不命中，搜索分支根本进不去
            .restAsText()
            .argCount(1)
            .arg(0, ArgSpec.any().label("本子号或搜索词"))
            .usage("jm 本子号 [zip|pdf] 或 jm 搜索词");

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        MatchResult<List<String>> result = CommandUtil.matchCommand(message.getText(-1), CMD_SPEC);
        if(!result.isMatched()){
            return false;
        }

        String arg = result.getArg(0);
        Matcher matcher = DOWNLOAD_ARG.matcher(arg);
        if (matcher.matches()) {
            String mode = matcher.group(2) == null ? "pdf" : matcher.group(2);
            handle(bot, message, matcher.group(1), mode);
            return true;
        }
        // 不是"本子号+模式"的形态，整段都当搜索词：名称可以带空格，也可以紧贴命令别名（jmqwe）
        handle(bot, message, arg, "pdf");
        return true;
    }

    private void handle(Bot bot, Message message, String finalAid, String mode) {
        try {
            if (!StringUtils.isNumeric(finalAid)) {
                // 根据名称搜索本子
                SearchResp searchResp = jmcomicService.search(finalAid, JmSearchSortEnum.VIEW);
                List<SearchResp.ContentItem> content = searchResp.getContent();
                if (CollectionUtils.isEmpty(content)) {
                    bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                            MessageHolder.instanceText(StrFormatter.format("未搜索到结果：{}", searchResp.getSearchQuery() != null ? searchResp.getSearchQuery() : finalAid)));
                    return;
                }
                sendSearchResult(bot, message, searchResp);
                return;
            }
            // mode 由 onMessage 统一给出，缺省即 pdf
            boolean generatePdf = mode.equalsIgnoreCase("pdf");
            // 同一JM已有任务执行或排队时直接提示，不再请求本子信息
            String occupied = jmcomicService.getJmOccupiedAction(String.valueOf(Long.parseLong(finalAid)));
            if (occupied != null) {
                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                        MessageHolder.instanceText(StrFormatter.format("此JM{}正在执行或排队等待{}，请勿重复提交",
                                finalAid, StringUtils.defaultIfBlank(occupied, "操作"))));
                return;
            }
            // 根据jm号下载本子
            BaseResp<Album> albumBaseResp = jmcomicService.requestAlbum(finalAid);
            if (!albumBaseResp.isSuccess()) {
                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                        MessageHolder.instanceText(albumBaseResp.getMsg()));
                return;
            }
            Album album = albumBaseResp.getData();
            sendAlbumInfo(bot, message, album);

            Consumer<BaseResp<File>> onDownloadResult = fileResp -> {
                if(!BaseResp.SUCCESS_CODE.equals(fileResp.getCode())){
                    bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                            MessageHolder.instanceText(fileResp.getMsg()));
                    return;
                }
                sendDownloadResult(bot, message, album.getId(), generatePdf, fileResp.getData());
            };

            BaseResp<File> resp = generatePdf
                    ? jmcomicService.downloadAlbumAsPdf(album, onDownloadResult)
                    : jmcomicService.downloadAlbumAsZip(album, onDownloadResult);
            if (resp.isQueued()) {
//                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
//                        MessageHolder.instanceText(resp.getMsg()));
            }
        } catch (Exception e) {
            // 异常信息可能是整页HTML/上游故障原文，这里统一截断成一句话，原文只进日志
            bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                    MessageHolder.instanceText(StrFormatter.format("下载【JM{}】异常：{}",
                            finalAid, JmFailMessages.abbreviate(e.getMessage(), "请稍后重试"))));
            log.error("处理本子下载命令异常 【{}】",finalAid,e);
        }
    }

    private void sendDownloadResult(Bot bot, Message message, Long albumId, boolean isPdf, File file) {
        List<ForwardMsgItem> forwardMsgs = new ArrayList<>();
        ForwardMsgItem instance1 = ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                MessageHolder.instanceText(
                        MessageFormat.format("【JM{0}】下载完成,正在上传QQ文件...", String.valueOf(albumId))
                )
        );
        forwardMsgs.add(instance1);

        String fileUrl = isPdf ? webResourceConfig.webHomePath()+ SysConstants.CONTEXT_PATH+"/jmcomic/download/pdf/"+albumId
                : webResourceConfig.webHomePath()+ SysConstants.CONTEXT_PATH+"/jmcomic/download/"+albumId;

        ForwardMsgItem instance3 = ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                MessageHolder.instanceText(
                        (isPdf ? "PDF保护密码：" : "ZIP解压密码：") + jmcomicService.describeArchivePassword(albumId))
                );
        forwardMsgs.add(instance3);

        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardMsgs);
        uploadFile(bot, message, file, fileUrl, isPdf);
    }

    private void uploadFile(Bot bot,Message message,File file, String fileUrl, boolean isPdf){
        String absolutePath = null;
        if (Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)) {
            absolutePath = file.getAbsolutePath();
        }else{
            log.info("qq客户端开始下载文件：{}",fileUrl);
            long l1 = System.currentTimeMillis();
            SyncResponse<DownloadFileResp> downloadFileRes = bot.downloadFile(fileUrl, 1, null, -1);
            log.info("qq客户端下载文件完成 cost:{} resp:{}",(System.currentTimeMillis() - l1),JSONObject.toJSONString(downloadFileRes));
            if (downloadFileRes == null || downloadFileRes.getData() == null || StringUtils.isBlank(downloadFileRes.getData().getFile())) {
                return;
            }
            absolutePath = downloadFileRes.getData().getFile();
        }
        log.info("qq客户端开始上传文件 {}",absolutePath);
        long l = System.currentTimeMillis();
        Consumer<SyncResponse<String>> respCallback =
                syncResponse ->
                        log.info(isPdf ? "上传本子pdf完成 cost:{} 响应：{}" : "上传本子zip完成 cost:{} 响应：{}",(System.currentTimeMillis() - l), JSONObject.toJSONString(syncResponse));
        if (MessageTypeEnum.group.getType().equals(message.getMessageType())) {
            bot.uploadGroupFile(message.getGroupId(), absolutePath, file.getName(), null, Duration.ofMinutes(25).toMillis(), respCallback);
        }else if(MessageTypeEnum.privat.getType().equals(message.getMessageType())){
            bot.uploadPrivateFile(message.getUserId(), absolutePath, file.getName(), Duration.ofMinutes(25).toMillis(), respCallback);
        }
    }

    private void sendAlbumInfo(Bot bot,Message message,Album album){
        StringBuilder albumInfoBuilder = new StringBuilder();
        albumInfoBuilder.append("开始下载本子：").append("JM"+album.getId());
        albumInfoBuilder.append("\n");
        albumInfoBuilder.append(album.getName());
        String tags = album.getTags() != null ? album.getTags().stream().filter(StringUtils::isNotBlank).distinct().collect(Collectors.joining("/")) : null;
        if (StringUtils.isNotBlank(tags) && message.isPrivateMsg()) {
            albumInfoBuilder.append("\n");
            albumInfoBuilder.append("标签："+tags);
        }
        String authors = album.getAuthor() != null ? album.getAuthor().stream().filter(StringUtils::isNotBlank).distinct().collect(Collectors.joining("，")) : null;
        if (StringUtils.isNotBlank(authors)) {
            albumInfoBuilder.append("\n");
            albumInfoBuilder.append("作者："+authors);
        }
        if (StringUtils.isNotBlank(album.getTotalViews())) {
            albumInfoBuilder.append("\n");
            albumInfoBuilder.append("观看数："+album.getTotalViews());
        }
        if (StringUtils.isNotBlank(album.getLikes())) {
            albumInfoBuilder.append("\n");
            albumInfoBuilder.append("点赞数："+album.getLikes());
        }
        bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                MessageHolder.instanceText(albumInfoBuilder.toString()));
    }

    private void sendSearchResult(Bot bot,Message message, SearchResp searchResp){
        boolean imageMode = Configs.getBool(ConfigKey.JM_SEARCH_RESULT_IMAGE_MODE, false);
        if (imageMode) {
            try {
                sendSearchResultImage(bot, message, searchResp);
                return;
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.JMCOMIC,"JM搜索结果转图片发送异常，回退为合并消息", e);
            }
        }
        sendSearchResultForward(bot, message, searchResp);
    }

    private List<SearchResp.ContentItem> limitSearchResultItems(List<SearchResp.ContentItem> content) {
        int defaultLimit = Integer.parseInt(ConfigKey.JM_SEARCH_RESULT_LIMIT.getDefaultValue());
        int limit = Configs.getInt(ConfigKey.JM_SEARCH_RESULT_LIMIT, defaultLimit);
        return CollUtil.sub(content, 0, limit > 0 ? limit : defaultLimit);
    }

    private void sendSearchResultForward(Bot bot, Message message, SearchResp searchResp) {
        List<SearchResp.ContentItem> content = limitSearchResultItems(searchResp.getContent());
        List<ForwardMsgItem> collect = new ArrayList<>();
        for (int i = 0; i < content.size(); i++) {
            SearchResp.ContentItem e = content.get(i);

            StringBuilder stringBuilder = new StringBuilder();
            stringBuilder.append("JM"+e.getId());

            if (StringUtils.isNotBlank(e.getName())) {
                stringBuilder.append("\n");
                stringBuilder.append(e.getName());
            }
            if (StringUtils.isNotBlank(e.getAuthor())) {
                stringBuilder.append("\n");
                stringBuilder.append("作者："+e.getAuthor());
            }

            String categoryListStr = Stream.of((e.getCategory() != null ? e.getCategory().getTitle() : null), (e.getCategorySub() != null ? e.getCategorySub().getTitle() : null))
                    .filter(StringUtils::isNotBlank).distinct().collect(Collectors.joining("/"));
            if (StringUtils.isNotBlank(categoryListStr)) {
                stringBuilder.append("\n");
                stringBuilder.append("分类："+categoryListStr);
            }
            if (Objects.nonNull(e.getUpdateAt())) {
                stringBuilder.append("\n");
                stringBuilder.append("更新时间："+ DateTimeUtil.dateTimeFormat(new Date(e.getUpdateAt() * 1000), DateTimeUtil.PatternEnum.yyyyMMddHHmmss));
            }
            stringBuilder.append("\n");
            stringBuilder.append(i + 1);
            List<MessageHolder> messageHolders = MessageHolder.instanceText(stringBuilder.toString());
            if (StringUtils.isNotBlank(e.getImage())) {
                messageHolders.add(0, MessageHolder.instanceImage(e.getImage()));
            }
            collect.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(), messageHolders));
        }
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), collect);
    }

    private void sendSearchResultImage(Bot bot, Message message, SearchResp searchResp) {
        String template = cn.hutool.core.io.FileUtil.readString(
                new File(FileUtil.getTemplateDir() + File.separator + SEARCH_RESULT_TEMPLATE),
                StandardCharsets.UTF_8
        );
        Map<String, Object> params = new HashMap<>();
        params.put("query", htmlEscape(searchResp.getSearchQuery()));
        params.put("total", htmlEscape(searchResp.getTotal()));
        List<SearchResp.ContentItem> content = searchResp.getContent();
        List<SearchResp.ContentItem> sub = limitSearchResultItems(content);
        params.put("items", buildSearchResultViewItems(sub));

        String html = HtmlToImageUtils.renderTemplate(template, params);
        String fileName = "jm-search-" + message.getSelfId() + "-" + IdUtil.uuid() + ".png";
        String outputDir = FileUtil.mkdirs(FileUtil.getJmcomicDir() + File.separator + SEARCH_RESULT_IMAGE_DIR).getAbsolutePath();
        String outputPath = outputDir + File.separator + fileName;
        HtmlToImageUtils.htmlToImage(html, outputPath, 1000);

        String imageUrl = Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)
                ? "file://" + outputPath
                : webResourceConfig.webResourcesJmcomicPathInClasses() + "/" + SEARCH_RESULT_IMAGE_DIR + "/" + fileName + "?t=" + System.currentTimeMillis();
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                Collections.singletonList(MessageHolder.instanceImage(imageUrl)));
    }

    private List<Map<String, String>> buildSearchResultViewItems(List<SearchResp.ContentItem> content) {
        if (CollectionUtils.isEmpty(content)) {
            return Collections.emptyList();
        }
        List<Map<String, String>> items = new ArrayList<>(content.size());
        for (int i = 0; i < content.size(); i++) {
            SearchResp.ContentItem e = content.get(i);
            Map<String, String> item = new HashMap<>();
            item.put("index", String.valueOf(i + 1));
            item.put("id", htmlEscape(e.getId()));
            item.put("name", htmlEscape(e.getName()));
            item.put("author", htmlEscape(e.getAuthor()));
            item.put("image", htmlEscape(JmcomicService.buildCoverUrl(Long.parseLong(e.getId()), null)));
            item.put("category", htmlEscape(Stream.of((e.getCategory() != null ? e.getCategory().getTitle() : null), (e.getCategorySub() != null ? e.getCategorySub().getTitle() : null))
                    .filter(StringUtils::isNotBlank).distinct().collect(Collectors.joining("/"))));
            item.put("updateAt", Objects.nonNull(e.getUpdateAt())
                    ? DateTimeUtil.dateTimeFormat(new Date(e.getUpdateAt() * 1000), DateTimeUtil.PatternEnum.yyyyMMddHHmmss)
                    : "");
            items.add(item);
        }
        return items;
    }

    private String htmlEscape(String text) {
        return StringUtils.isNotBlank(text) ? Entities.escape(text) : "";
    }
}
