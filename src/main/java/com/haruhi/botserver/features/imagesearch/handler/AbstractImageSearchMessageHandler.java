package com.haruhi.botserver.features.imagesearch.handler;

import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * 识图消息处理器基类
 * <p>
 * 「能不能接这条消息」只由 {@code support(Message)} 回答：分组开关等廉价准入条件全部放在这里，
 * 由 MessageDispatcher 在进入 onMessage（及其触发解析、缓存写入）之前先判定；
 * 触发匹配、等待图片状态、发消息等有副作用的逻辑仍留在 onMessage
 */
@Slf4j
public abstract class AbstractImageSearchMessageHandler implements IAllMessageHandler {

    private final ImageSearchProviderFactory imageSearchProviderFactory;
    private final ImageSearchTriggerResolver triggerResolver = new ImageSearchTriggerResolver();

    protected AbstractImageSearchMessageHandler(ImageSearchProviderFactory imageSearchProviderFactory) {
        this.imageSearchProviderFactory = imageSearchProviderFactory;
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        ImageSearchMatch match = triggerResolver.resolve(bot, message, regex());
        if (!match.isMatched()) {
            return false;
        }

        if (match.isWaitingImage()) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), MessageHolder.instanceText(waitingImageMessage()));
            return true;
        }

        startSearch(bot, message, match);
        return true;
    }

    protected abstract String regex();

    protected ImageSearchProviderType providerType() {
        throw new UnsupportedOperationException("providerType must be supplied by single-provider handlers");
    }

    protected abstract String startSearchMessage();

    protected List<ImageSearchProvider> providers() {
        return List.of(imageSearchProviderFactory.getProvider(providerType()));
    }

    protected String waitingImageMessage() {
        return "图呢！";
    }

    protected String errorPrefix() {
        return "识图异常：";
    }

    private void startSearch(Bot bot, Message message, ImageSearchMatch match) {
        String s = this.startSearchMessage();
        if (StringUtils.isNotBlank(s)) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), MessageHolder.instanceText(s));
        }
        for (ImageSearchProvider provider : providers()) {
            try {
                provider.search(bot, message, match.getReplyMessage(), match.getImageUrl());
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.IMAGE_SEARCH,"{}{} provider:{}", errorPrefix(), match.getImageUrl(), provider.type(), e);
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText(provider.type() + " " + errorPrefix() + e.getMessage()));
            }
        }
        triggerResolver.clear(match.getCacheKey());
    }
}
