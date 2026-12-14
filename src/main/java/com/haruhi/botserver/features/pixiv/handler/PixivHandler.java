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


    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        // 0 个参数是合法形态（"pix" 裸命令 = 随机看图），所以下限必须是 0；
        // 写成 1~20 会让裸命令静默失效，且 pixr 裸命令会掉到这里被当成 tag "r"。
        // 另外 "pix" 是 "pixr"/"pix统计" 的前缀，这两个由权重更高的 handler 先消费。
        MatchResult<List<String>> matchResult = CommandUtil.matchCommand(message.getText(-1), CommandSpec.aliases("pix")
                .argCountBetween(0, 20));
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
