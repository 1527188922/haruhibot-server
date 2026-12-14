package com.haruhi.botserver.administration.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.handler.IMessageHandler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.dispatch.MessageDispatcher;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.ObjectProvider;

@Slf4j
@Component
public class HelpHandler implements IAllMessageHandler {
    private final ObjectProvider<MessageDispatcher> dispatcherProvider;

    public HelpHandler(ObjectProvider<MessageDispatcher> dispatcherProvider) {
        this.dispatcherProvider = dispatcherProvider;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_860.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_860.getName();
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
        MatchResult matchResult = CommandUtil.eq(message.getText(-1), "/all|/help|所有功能|显示所有功能");
        if (!matchResult.isMatched()) {
            return false;
        }

        StringBuilder stringBuilder = new StringBuilder("所有功能：\n");
        for (IMessageHandler eventType : dispatcherProvider.getObject().getContainer()) {
            stringBuilder.append("id：").append(eventType.weight()).append("\n");
            stringBuilder.append("名称：").append(eventType.funName()).append("\n");
        }
        bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText(stringBuilder.toString()));
        return true;
    }

}
