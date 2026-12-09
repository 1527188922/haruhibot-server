package com.haruhi.botserver.features.pixiv.handler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.features.pixiv.service.PixivSqliteService;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Stream;

@Slf4j
@Component
@RequiredArgsConstructor
public class PixivRHandler implements IAllMessageHandler {


    private final PixivSqliteService pixivSqliteService;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_820.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_820.getName();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        if (!message.isTextOrAtBotMsg()) {
            return false;
        }

        MatchResult<List<String>> matchResult = CommandUtil.matchCommand(message.getText(-1), CommandSpec.aliases("pixr")
                .argCountBetween(1, 20));//参数数量在1-20个之间（tag数量）

        if (!matchResult.isMatched()) {
            return false;
        }
        List<String> tags = matchResult.getData().stream()
                .flatMap(s -> Stream.of(s.split(",|，")))
                .filter(StringUtils::isNotBlank)
                .distinct()
                .toList();
        pixivSqliteService.roundSend(bot,20,true, tags, message);
        return true;
    }
}
