package com.haruhi.botserver.features.chatsummary.handler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.chatsummary.service.ChatSummaryService;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.LockKeys;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 群聊昨日总结命令入口。
 * <p>
 * 只响应群消息，只总结 T-1 的全量聊天记录；同一个群、同一个 bot、同一天同时只允许一个
 * 生成任务，重复触发由 {@link KeyedGate} 快速失败并立即提示。
 */
@Component
@Slf4j
public class ChatSummaryHandler implements IGroupMessageHandler {

    /**
     * 总结包含 AI 调用与 Playwright 渲染，超过这个时长还有人来抢基本可判定上次卡住了。
     */
    private static final Duration STUCK_WARN_AFTER = Duration.ofMinutes(15);

    /**
     * 命令按前缀匹配，这里只接受 0 参数的完全匹配；多余内容（例如“昨天总结的挺好的”）
     * 返回 unmatched/fail 时直接让位给后续 Handler，避免误消费正常聊天。
     */
    private static final CommandSpec CMD = CommandSpec.aliases("昨日总结|群聊总结|昨天聊天总结")
            .argCount(0)
            .usage("昨日总结");

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATE_KEY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final ChatSummaryService chatSummaryService;

    public ChatSummaryHandler(ChatSummaryService chatSummaryService) {
        this.chatSummaryService = chatSummaryService;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_535.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_535.getName();
    }

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用。
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onGroup(Bot bot, Message message) {
        MatchResult<List<String>> match = CommandUtil.matchCommand(message.getText(-1), CMD);
        if (!match.isMatched()) {
            return false;
        }
        if (message.getSelfId() == null || message.getGroupId() == null) {
            return false;
        }
        if (StringUtils.isBlank(Configs.getStr(ConfigKey.DEEP_SEEK_API_KEY, ""))) {
            bot.sendGroupMessage(message.getGroupId(),
                    MessageHolder.instanceText("请先配置 DeepSeek API Key（ds.api.key）后再使用聊天总结。"));
            return true;
        }

        LocalDate summaryDate = LocalDate.now(ZoneId.systemDefault()).minusDays(1);
        String dateKey = summaryDate.format(DATE_KEY_FORMAT);
        KeyedGate.submit(
                LockKeys.chatSummary(message.getSelfId(), message.getGroupId(), dateKey),
                "聊天总结-" + message.getGroupId(),
                STUCK_WARN_AFTER,
                () -> bot.sendGroupMessage(message.getGroupId(), MessageHolder.instanceText(
                        "昨天（" + summaryDate.format(DATE_FORMAT) + "）的聊天总结正在生成中，出来就直接发出来")),
                () -> chatSummaryService.summarizeAndSend(bot, message, summaryDate)
        );
        return true;
    }
}
