package com.haruhi.botserver.administration.handler;

import com.haruhi.botserver.bot.handler.IPrivateMessageHandler;

import com.haruhi.botserver.shared.annotation.SuperuserAuthentication;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.error.BusinessException;
import com.haruhi.botserver.administration.service.SystemService;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;


@Component
@Slf4j
public class RestartBotHandler implements IPrivateMessageHandler {

    @Override
    public int weight() {
        return HandlerWeightEnum.W_190.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_190.getName();
    }

    @Autowired
    private SystemService systemService;

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    @SuperuserAuthentication
    public boolean onPrivate(Bot bot, Message message) {
        MatchResult matchResult = CommandUtil.eq(message.getText(-1), "/restart|/重启");
        if (!matchResult.isMatched()) {
            return false;
        }
        handle(bot, message);
        return true;
    }

    private void handle(Bot bot, Message message) {
        try {
            systemService.restartBot();
        }catch (BusinessException e){
            bot.sendPrivateMessage(message.getUserId(), MessageHolder.instanceText(e.getErrorMsg()));
            return;
        }
        bot.sendPrivateMessage(message.getUserId(), MessageHolder.instanceText("重启命令已执行"));
    }

}
