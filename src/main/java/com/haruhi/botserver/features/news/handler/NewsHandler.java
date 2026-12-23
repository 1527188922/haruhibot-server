package com.haruhi.botserver.features.news.handler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

@Slf4j
@Component
public class NewsHandler implements IAllMessageHandler {

    private final List<NewsImageProvider> providers;

    public NewsHandler(List<NewsImageProvider> providers) {
        providers.sort(Comparator.comparing(NewsImageProvider::sort));
        this.providers = providers;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_400.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_400.getName();
    }

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        String text = message.getText(-1);

        MatchResult matchResult = CommandUtil.eq(text, "今日新闻|今日要闻|看新闻|今日热点");
        if(!matchResult.isMatched()){
            return false;
        }
        handle(bot, message);
        return true;
    }

    private void handle(Bot bot, Message message){

        List<String> imageUrls = new ArrayList<>();
        for (NewsImageProvider provider : providers) {
            try {
                String imageUrl = provider.imageUrl();
                if (StringUtils.isBlank(imageUrl)) {
                    continue;
                }
                imageUrls.add(imageUrl);
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.NEWS, "获取新闻图片异常 provider:{}", provider.name(), e);
            }
        }

        if (imageUrls.isEmpty()) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    MessageHolder.instanceText("今日新闻图片获取失败"));
            return;
        }

        String date = DateTimeUtil.dateTimeFormat(System.currentTimeMillis(), DateTimeUtil.PatternEnum.yyyyMMdd);
        String title = date + "新闻";

        if (message.isPrivateMsg()) {
            for (int i = 0; i < imageUrls.size(); i++) {
                if (i > 0) {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                bot.sendPrivateMessage(message.getUserId(),
                        Collections.singletonList(MessageHolder.instanceImage(imageUrls.get(i))));
            }
            return;
        }

        List<ForwardMsgItem> forwardMsgItems = new ArrayList<>();
        forwardMsgItems.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                MessageHolder.instanceText(title)));
        for (String imageUrl : imageUrls) {
            forwardMsgItems.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                    MessageHolder.instanceImage(imageUrl)));
        }
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardMsgItems);
    }
}
