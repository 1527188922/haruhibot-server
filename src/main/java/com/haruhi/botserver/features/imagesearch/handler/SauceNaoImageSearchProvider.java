package com.haruhi.botserver.features.imagesearch.handler;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.imagesearch.client.PicImageSearchFactory;
import com.haruhi.botserver.features.imagesearch.client.SearchInput;
import com.haruhi.botserver.features.imagesearch.client.SearchItem;
import com.haruhi.botserver.features.imagesearch.client.SearchResponse;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.select.Elements;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 提供SauceNao识图
 */
@Component
@Slf4j
public class SauceNaoImageSearchProvider implements ImageSearchProvider {

    private static final double MIN_SIMILARITY = 70D;
    private static final int MAX_ERROR_MESSAGE_LENGTH = 200;

    private final PicImageSearchFactory picImageSearchFactory;

    public SauceNaoImageSearchProvider(PicImageSearchFactory picImageSearchFactory) {
        this.picImageSearchFactory = picImageSearchFactory;
    }

    @Override
    public ImageSearchProviderType type() {
        return ImageSearchProviderType.SAUCENAO;
    }

    @Override
    public void search(Bot bot, Message message, Message replyMessage, String imageUrl) {
        String apiKey = Configs.getStr(ConfigKey.SEARCH_IMG_SAUCENAO_APIKEY, null);
        try {
            SearchResponse searchResponse = picImageSearchFactory.sauceNao()
                    .apiKey(apiKey)
                    .search(SearchInput.byUrl(imageUrl));
            List<SearchItem> resultList = new ArrayList<>(searchResponse.getRaw());
            if (CollectionUtils.isEmpty(resultList)) {
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), MessageHolder.instanceText("SauceNao：未搜索到结果"));
                return;
            }
            resultList.removeIf(item -> item.getSimilarity() < MIN_SIMILARITY);
            if (CollectionUtils.isEmpty(resultList)) {
                String format = MessageFormat.format("SauceNao：没有相似度达到{0}%的搜索结果", String.valueOf((int) MIN_SIMILARITY));
                log.info(format);
//                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
//                        MessageHolder.instanceText(format));
                return;
            }
            resultList.sort(Comparator.comparingDouble(SearchItem::getSimilarity).reversed());
            sendResult(bot, resultList, message);
        } catch (Exception e) {
            String s = resolveErrorMessage(e);
            DbLog.error(BusinessModuleEnum.IMAGE_SEARCH, "SauceNao：{}", s);
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    MessageHolder.instanceText("SauceNao：" + s));
        }
    }

    private String resolveErrorMessage(Exception e) {
        String message = e.getMessage();
        if (StringUtils.isBlank(message)) {
            return "未知异常";
        }
        int htmlStart = htmlStartIndex(message);
        if (htmlStart < 0) {
            return message;
        }
        Document document = Jsoup.parse(message.substring(htmlStart));
        String title = document.title();
        if (StringUtils.isNotBlank(title)) {
            return StringUtils.abbreviate(title.trim(), MAX_ERROR_MESSAGE_LENGTH);
        }
        Elements headings = document.select("h1");
        if (!headings.isEmpty() && StringUtils.isNotBlank(headings.first().text())) {
            return StringUtils.abbreviate(headings.first().text(), MAX_ERROR_MESSAGE_LENGTH);
        }
        String text = document.text();
        return StringUtils.isNotBlank(text) ? StringUtils.abbreviate(text, MAX_ERROR_MESSAGE_LENGTH) : "服务器异常，请稍后再试";
    }

    private int htmlStartIndex(String message) {
        int doctypeIndex = StringUtils.indexOfIgnoreCase(message, "<!doctype html");
        int htmlIndex = StringUtils.indexOfIgnoreCase(message, "<html");
        if (doctypeIndex < 0) {
            return htmlIndex;
        }
        if (htmlIndex < 0) {
            return doctypeIndex;
        }
        return Math.min(doctypeIndex, htmlIndex);
    }

    private void sendResult(Bot bot, List<SearchItem> resultList, Message message) {
        List<ForwardMsgItem> forwardMsgs = new ArrayList<>();
        for (SearchItem result : resultList) {
            forwardMsgs.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(), MessageHolder.instanceText(getItemMsg(result))));
        }
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardMsgs);
    }

    private String getItemMsg(SearchItem result) {
        StringBuilder strBui = new StringBuilder();
        if (result.getSimilarity() > 0D) {
            strBui.append(MessageFormat.format("相似度：{0}\n", result.getSimilarity() + "%"));
        }
        appendLine(strBui, "标题", result.getTitle());
        appendLine(strBui, "来源", result.getSource());
        appendLine(strBui, "数据来源", stringExtra(result, "index_name"));

        JSONObject data = originData(result);
        appendLine(strBui, "日语名", data == null ? null : data.getString("jp_name"));
        appendLine(strBui, "出处", data == null ? null : data.getString("material"));
        String pixivId = data == null ? null : data.getString("pixiv_id");
        appendLine(strBui, "pid", pixivId);
        appendLine(strBui, "作者", firstNonBlank(data == null ? null : data.getString("member_name"), result.getAuthor()));
        appendCreator(strBui, data);
        appendLine(strBui, "twitter作者id", data == null ? null : data.getString("twitter_user_id"));
        appendExtUrls(strBui, result, data);
        appendLine(strBui, "缩略图", result.getThumbnail());
        if (StringUtils.isNotBlank(pixivId)) {
            strBui.append(MessageFormat.format("原图链接：https://pixiv.re/{0}.jpg", pixivId));
        }
        return strBui.toString();
    }

    private JSONObject originData(SearchItem result) {
        if (result.getOrigin() instanceof JSONObject origin) {
            return origin.getJSONObject("data");
        }
        return null;
    }

    private void appendCreator(StringBuilder strBui, JSONObject data) {
        if (data == null) {
            return;
        }
        Object creator = data.get("creator");
        if (creator == null) {
            return;
        }
        if (creator instanceof JSONArray array && !array.isEmpty()) {
            appendLine(strBui, "作者", array.getString(0));
            return;
        }
        String creatorText = creator.toString();
        try {
            List<?> list = JSONObject.parseObject(creatorText, List.class);
            if (!list.isEmpty()) {
                appendLine(strBui, "作者", String.valueOf(list.getFirst()));
                return;
            }
        } catch (Exception ignored) {
            // creator can also be a plain string.
        }
        appendLine(strBui, "作者", creatorText);
    }

    private void appendExtUrls(StringBuilder strBui, SearchItem result, JSONObject data) {
        JSONArray extUrls = data == null ? null : data.getJSONArray("ext_urls");
        if (extUrls != null) {
            for (Object extUrl : extUrls) {
                appendLine(strBui, "地址", String.valueOf(extUrl));
            }
            return;
        }
        Object extraUrls = result.getExtra().get("ext_urls");
        if (extraUrls instanceof JSONArray array) {
            for (Object extUrl : array) {
                appendLine(strBui, "地址", String.valueOf(extUrl));
            }
        }
    }

    private String stringExtra(SearchItem result, String key) {
        Object value = result.getExtra().get(key);
        return value == null ? null : String.valueOf(value);
    }

    private String firstNonBlank(String first, String second) {
        return StringUtils.isNotBlank(first) ? first : second;
    }

    private void appendLine(StringBuilder strBui, String label, String value) {
        if (StringUtils.isNotBlank(value)) {
            strBui.append(MessageFormat.format("{0}：{1}\n", label, value));
        }
    }
}
