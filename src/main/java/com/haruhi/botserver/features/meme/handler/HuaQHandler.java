package com.haruhi.botserver.features.meme.handler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.features.meme.support.FaceGifTemplates;
import com.haruhi.botserver.features.meme.support.FaceReplySender;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.tuple.Pair;
import org.springframework.stereotype.Component;

import java.io.File;

@Component
@Slf4j
@RequiredArgsConstructor
public class HuaQHandler implements IGroupMessageHandler {

    private final FaceReplySender faceReplySender;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_270.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_270.getName();
    }

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextMsg() && message.isAtMsg() && !message.isAtSelf();
    }

    @Override
    public boolean onGroup(Bot bot, Message message) {
        MatchResult<Pair<String, String>> pairMatchResult = matches(message);
        if (!pairMatchResult.isMatched()) {
            return false;
        }

        Pair<String, String> data = pairMatchResult.getData();
        Long groupId = message.getGroupId();
        try {
            File file = FaceGifTemplates.ensureHuaQ(
                    Long.parseLong(data.getLeft()), Long.parseLong(data.getRight()));
            faceReplySender.send(bot, groupId, file);
        } catch (Exception e) {
            log.error("发送huaQ表情异常", e);
        }
        return true;
    }

    private MatchResult<Pair<String, String>> matches(Message message) {
        if (!message.isTextMsg() || !message.isAtMsg() || message.isAtSelf()) {
            return MatchResult.unmatched();
        }
        String text = message.getText(-1);
        MatchResult matchResult = CommandUtil.eq(text, "撅|撅你|撅撅你|超超你|超你|超市你|超死你|操你|操死你|草你|草饲你");
        if (matchResult.isMatched()) {
            return MatchResult.matched(Pair.of(String.valueOf(message.getUserId()), message.getAtQQs().getFirst()));
        }

        MatchResult matchResult1 = CommandUtil.eq(text, "撅我|超我|撅撅我|超超我|超市我|超死我|操我|操死我|草我|草饲我");
        if (matchResult1.isMatched()) {
            return MatchResult.matched(Pair.of(message.getAtQQs().getFirst(), String.valueOf(message.getUserId())));
        }
        return MatchResult.unmatched();
    }
}
