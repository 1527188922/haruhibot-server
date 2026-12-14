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

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        // 参数即 tag，数量 0~20：0 个是"pixr"裸命令，随机发 r18 图，属于合法形态
        MatchResult<List<String>> matchResult = CommandUtil.matchCommand(message.getText(-1), CommandSpec.aliases("pixr")
                .argCountBetween(0, 20));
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
