package com.haruhi.botserver.features.reply.handler;

import com.haruhi.botserver.bot.handler.IGroupMessageHandler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.features.ai.service.AiScopeService;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.bot.session.Bot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class OneMoreHandler implements IGroupMessageHandler {

    private final AiScopeService aiScopeService;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_990.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_990.getName();
    }

    @Override
    public boolean handleSelfMsg() {
        return true;
    }

    private final ConcurrentHashMap<String, Pair<String,Boolean>> msgCache = new ConcurrentHashMap<>();

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        // AI 已接管的会话由 DeepSeekChatHandler 负责复读判定
        return !aiScopeService.enabled(message);
    }

    @Override
    public boolean onGroup(Bot bot, Message message) {
        handle(bot, message);
        return false;
    }

    private void handle(Bot bot, Message message){
        String groupIdStr = String.valueOf(message.getGroupId())+message.getSelfId();
        Pair<String, Boolean> pair = msgCache.get(groupIdStr);
        if(pair == null){
            putMsg(message);
            return;
        }

        if (pair.getLeft().equals(message.getRawMessage())) {
            if (!pair.getRight()) {
                bot.sendGroupMessage(message.getGroupId(), message.getMessage());
                pair.setValue(true);
            }
        }else{
            msgCache.remove(groupIdStr);
            putMsg(message);
        }
    }

    private void putMsg(Message message){
        if (!message.isPicMsg()) {
            msgCache.put(String.valueOf(message.getGroupId())+message.getSelfId(), MutablePair.of(message.getRawMessage(),false));
        }
    }

}
