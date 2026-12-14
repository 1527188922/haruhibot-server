package com.haruhi.botserver.administration.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;


import com.haruhi.botserver.shared.annotation.SuperuserAuthentication;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.administration.service.SystemService;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.LockKeys;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Slf4j
@Component
@RequiredArgsConstructor
public class RefreshCacheHandler implements IAllMessageHandler {

    /**
     * 清缓存 + 重读配置 + 从库重建，正常几百毫秒到几秒。
     * 超过这个时长还有人来抢，基本可以判定上一次卡住了（例如某个 load 卡在数据库/文件上）
     */
    private static final Duration STUCK_WARN_AFTER = Duration.ofMinutes(5);

    private final SystemService systemService;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_200.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_200.getName();
    }

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    @SuperuserAuthentication
    public boolean onMessage(Bot bot, Message message) {
        MatchResult matchResult = CommandUtil.eq(message.getText(-1), "刷新缓存");
        if (!matchResult.isMatched()){
            return false;
        }

        // 占位成功就派发到后台，onMessage 立刻返回；全局同一时刻只允许一份刷新任务。
        // 抢不到只回一句，不排队——刷新是全局操作，排队等于让用户干等一次必然重复的工作。
        // 原来这里是 static AtomicBoolean：没有持有者、没有已跑时长、卡死了不打日志，也没有统一 key 可查。
        KeyedGate.submit(LockKeys.systemReload(),
                "刷新缓存-" + message.getSelfId(),
                STUCK_WARN_AFTER,
                () -> bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText("正在刷新中...")),
                () -> refresh(bot, message));
        return true;
    }

    private void refresh(Bot bot, Message message) {
        long start = System.currentTimeMillis();
        try {
            // clear + load 必须成对执行：分开调用会在两步之间给别的线程留出"只清不载"的窗口
            systemService.reloadAll(3);
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    MessageHolder.instanceText("刷新缓存完成\n耗时：" + (System.currentTimeMillis() - start) + "ms"));
        } catch (Exception e) {
            // 跑在后台线程上，异常没人接：必须自己回一条，否则用户只看到"正在刷新中..."然后永远没有下文
            log.error("刷新缓存异常", e);
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    MessageHolder.instanceText("刷新缓存异常：" + e.getMessage()));
        }
    }
}
