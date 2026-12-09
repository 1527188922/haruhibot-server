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
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Stream;


@Component
@RequiredArgsConstructor
public class PixivHandler implements IAllMessageHandler {
    @Override
    public int weight() {
        return HandlerWeightEnum.W_740.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_740.getName();
    }

    private final PixivSqliteService pixivSqliteService;


    @Override
    public boolean onMessage(Bot bot, Message message) {
        if (!message.isTextOrAtBotMsg()) {
            return false;
        }

        MatchResult<List<String>> matchResult = CommandUtil.matchCommand(message.getText(-1), CommandSpec.aliases("pix")
                .argCountBetween(1, 20));
        if (!matchResult.isMatched()) {
            return false;
        }
        List<String> tags = matchResult.getData().stream()
                .flatMap(s -> Stream.of(s.split(",|，")))
                .filter(StringUtils::isNotBlank)
                .distinct()
                .toList();

        pixivSqliteService.roundSend(bot,20,null, tags, message);
        return true;
    }

}
