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
import com.haruhi.botserver.integration.onebot.model.SendMsgResp;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import lombok.extern.slf4j.Slf4j;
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
@Slf4j
public class AvscanImageSearchProvider implements ImageSearchProvider {

    private static final String BASE_URL = "https://www.avscan.cc";
    private static final DecimalFormat SIMILARITY_FORMAT = new DecimalFormat("0.00");
    private static final long FORWARD_SEND_TIMEOUT_MILLIS = 30_000L;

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
            log.info("avscan：未搜索到结果");
//            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
//                    MessageHolder.instanceText("avscan：未搜索到结果"));
            return;
        }
        List<ForwardMsgItem> forwardMsgs = new ArrayList<>();
        for (SearchItem result : results) {
            forwardMsgs.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                    resultToMessageHolders(result)));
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

    private List<MessageHolder> resultToMessageHolders(SearchItem result) {
        List<MessageHolder> messageHolders = new ArrayList<>();
        messageHolders.addAll(MessageHolder.instanceText(resultToText(result)));
        for (String thumb : resultToThumbs(result)) {
            messageHolders.add(MessageHolder.instanceImage(thumb));
        }
        return messageHolders;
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
