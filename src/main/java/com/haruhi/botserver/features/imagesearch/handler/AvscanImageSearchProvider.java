package com.haruhi.botserver.features.imagesearch.handler;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.features.imagesearch.client.PicImageSearchFactory;
import com.haruhi.botserver.features.imagesearch.client.SearchInput;
import com.haruhi.botserver.features.imagesearch.client.SearchItem;
import com.haruhi.botserver.features.imagesearch.client.SearchResponse;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;

/**
 * avscan 识图提供者：按番号展示相似度与预览图
 */
@Component
public class AvscanImageSearchProvider implements ImageSearchProvider {

    private static final String BASE_URL = "https://www.avscan.cc";
    private static final DecimalFormat SIMILARITY_FORMAT = new DecimalFormat("0.00");

    private final PicImageSearchFactory picImageSearchFactory;

    public AvscanImageSearchProvider(PicImageSearchFactory picImageSearchFactory) {
        this.picImageSearchFactory = picImageSearchFactory;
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
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    MessageHolder.instanceText("avscan：未搜索到结果"));
            return;
        }
        List<ForwardMsgItem> forwardMsgs = new ArrayList<>();
        for (SearchItem result : results) {
            forwardMsgs.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                    resultToMessageHolders(result)));
        }
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardMsgs);
    }

    private List<MessageHolder> resultToMessageHolders(SearchItem result) {
        List<MessageHolder> messageHolders = new ArrayList<>();
        String text = "番号：" + result.getTitle() + "\n"
                + "相似度：" + SIMILARITY_FORMAT.format(result.getSimilarity()) + "%";
        messageHolders.addAll(MessageHolder.instanceText(text));
        Object framesObj = result.getExtra().get("frames");
        if (framesObj instanceof JSONArray frames) {
            for (Object obj : frames) {
                JSONObject frame = (JSONObject) obj;
                String thumb = fullThumbUrl(frame.getString("thumb"));
                if (StringUtils.isNotBlank(thumb)) {
                    messageHolders.add(MessageHolder.instanceImage(thumb));
                }
            }
        }
        return messageHolders;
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
