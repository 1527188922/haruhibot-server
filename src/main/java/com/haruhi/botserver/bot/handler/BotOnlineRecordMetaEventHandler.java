package com.haruhi.botserver.bot.handler;

import com.haruhi.botserver.administration.persistence.entity.BotOnlineRecordSqlite;
import com.haruhi.botserver.administration.service.BotOnlineRecordService;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.integration.onebot.model.MetaEventEnum;
import com.haruhi.botserver.integration.onebot.model.SubTypeEnum;
import com.haruhi.botserver.integration.onebot.model.event.MetaEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 机器人QQ上下线记录
 * 只处理 lifecycle 的 connect/enable（在线）与 disable（离线），心跳等其余事件直接忽略。
 * <p>
 * 重复上报由 MetaEventDispatcher 统一通过防抖丢弃：同一会话内同种子类型的短时间内重复上报只记录一次，
 * 间隔较久的真实上下线事件仍会正常记录。
 */
@Slf4j
@Component
public class BotOnlineRecordMetaEventHandler implements IDebounceableMetaEventHandler {

    /**
     * 同一会话同种子类型的防抖窗口，重复上报通常在同一秒内到达
     */
    private static final long DEBOUNCE_WINDOW_MILLIS = TimeUnit.SECONDS.toMillis(10);

    @Autowired
    private BotOnlineRecordService botOnlineRecordService;

    @Override
    public boolean support(MetaEvent event) {
        return event != null
                && MetaEventEnum.lifecycle.name().equals(event.getMetaEventType())
                && isRecordable(event.getSubType());
    }

    @Override
    public DebounceParam debounceParam(MetaEvent event) {
        return DebounceParam.of(event, DEBOUNCE_WINDOW_MILLIS);
    }

    @Override
    public void onMetaEvent(Bot bot, MetaEvent event) {
        String subType = event.getSubType();
        Long selfId = event.getSelfId();
        if (selfId == null) {
            log.warn("上下线事件缺少selfId，已忽略 subType:{}", subType);
            return;
        }
        try {
            BotOnlineRecordSqlite record = new BotOnlineRecordSqlite();
            record.setSelfId(selfId);
            record.setSessionId(bot.getSessionId());
            record.setSubType(subType);
            // 事件时间取上报时间戳，避免前置处理（刷新bot信息、加载群聊好友）导致的写入延迟
            record.setEventTime(event.getTime() != null ? event.getTime() * 1000 : System.currentTimeMillis());
            record.setRaw(event.getRawMsg());
            botOnlineRecordService.save(record);
            log.info("记录机器人上下线事件 selfId:{} subType:{} sessionId:{}", selfId, subType, bot.getSessionId());
        } catch (Exception e) {
            log.error("记录机器人上下线事件异常 selfId:{} subType:{}", selfId, subType, e);
        }
    }

    /**
     * 只记录在线事件（connect/enable）与离线事件（disable）
     */
    private boolean isRecordable(String subType) {
        return BotOnlineRecordService.isOnline(subType) || SubTypeEnum.disable.name().equals(subType);
    }
}
