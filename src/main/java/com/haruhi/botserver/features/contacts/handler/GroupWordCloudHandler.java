package com.haruhi.botserver.features.contacts.handler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.shared.constant.TimeUnitEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.MessageHolderTypeEnum;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.features.chatrecord.service.ChatRecordService;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.shared.util.LockKeys;
import com.haruhi.botserver.bot.session.Bot;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;


@Slf4j
@Component
public class GroupWordCloudHandler implements IGroupMessageHandler {

    /**
     * 词云是分钟级任务：超过这个时长还有人来抢，基本可以判定上一次卡住了
     */
    private static final Duration STUCK_WARN_AFTER = Duration.ofMinutes(30);

    @Override
    public int weight() {
        return HandlerWeightEnum.W_540.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_540.getName();
    }

    @Autowired
    private ChatRecordService chatRecordService;

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     * 仅支持群消息且只包含纯文本，或同时包含文本和 at（且只有这两种）
     */
    @Override
    public boolean support(Message message) {
        return message.isTextMsgOnly() || message.isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.at);
    }

    private RegexEnum matching(String command){
        if(command.matches(RegexEnum.YEAR.regex)){
            return RegexEnum.YEAR;
        }else if (command.matches(RegexEnum.MONTH.regex)){
            return RegexEnum.MONTH;
        }else if(command.matches(RegexEnum.WEEK.regex)){
            return RegexEnum.WEEK;
        }else if(command.matches(RegexEnum.DAY.regex)){
            return RegexEnum.DAY;
        }
        return null;
    }

    @Override
    public boolean onGroup(Bot bot, Message message) {
        RegexEnum matching = matching(message.getText(-1).trim());
        if (matching == null) {
            return false;
        }
        // 最多只支持@一个人（排除@机器人自身与@全体）
        long atCount = message.getAtQQs().stream()
                .filter(qq -> !"all".equals(qq) && !String.valueOf(message.getSelfId()).equals(qq))
                .distinct()
                .count();
        if (atCount > 1) {
            bot.sendGroupMessage(message.getGroupId(), MessageHolder.instanceText("最多只支持@一个人"));
            return true;
        }
        // 占位成功就派发到后台，onGroup 立刻返回；同一个群同一个 bot 同一时刻只允许一份词云任务。
        // 抢不到就回一句，不排队——词云是分钟级任务，排队等于让用户干等。
        KeyedGate.submit(LockKeys.wordCloud(message.getSelfId(), message.getGroupId()),
                "群词云-" + message.getGroupId(),
                STUCK_WARN_AFTER,
                () -> bot.sendGroupMessage(message.getGroupId(),
                        MessageHolder.instanceText("词云正在生成中，莫着急...")),
                () -> chatRecordService.sendWordCloudImage(bot, matching, message));
        return true;
    }

    @Getter
    @AllArgsConstructor
    public enum RegexEnum{
        YEAR("年度词云",TimeUnitEnum.YEAR),
        MONTH("本月词云",TimeUnitEnum.MONTH),
        WEEK("本周词云",TimeUnitEnum.WEEK),
        DAY("今日词云",TimeUnitEnum.DAY);

        private final String regex;
        private final TimeUnitEnum unit;
    }

}
