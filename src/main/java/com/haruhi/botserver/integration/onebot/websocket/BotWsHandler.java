package com.haruhi.botserver.integration.onebot.websocket;

import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.bot.session.BotContainer;

import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.features.notify.service.BotEventNotifier;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.bot.dispatch.EventRouter;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.event.BaseEvent;
import com.haruhi.botserver.shared.context.EventContext;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 机器人反向ws入口
 * <p>
 * 机器人是服务端，gocq（客户端）使用反向ws连接
 */
@Slf4j
@Component
public class BotWsHandler extends TextWebSocketHandler {

    @Autowired
    private EventRouter eventRouter;
    @Autowired
    private BotWsState botWsState;
    @Autowired
    private BotEventNotifier botEventNotifier;

    /** 主动停止时先记下 sessionId -> botId，连接关闭后容器已清空，靠它补上 QQ 号 */
    private final Map<String, Long> closingBotIds = new ConcurrentHashMap<>();

    public void stop(){
        botWsState.stop();
        for (Bot bot : BotContainer.getBots()) {
            if (bot.getId() != null && bot.getSessionId() != null) {
                closingBotIds.put(bot.getSessionId(), bot.getId());
            }
        }
        // 关闭连接会照常触发 afterConnectionClosed，走同一条掉线通知，不再单独发「接入已停止」
        BotContainer.removeAllClient();
    }
    public void start(){
        botWsState.start();
    }

    @Override
    public void afterConnectionEstablished(final WebSocketSession session) throws Exception {
        closingBotIds.remove(session.getId());
        BotContainer.add(null,session);
        DbLog.info(BusinessModuleEnum.BOT_WS,
                "客户端连接成功,sessionId:{}，客户端数量：{}", session.getId(),BotContainer.getConnections());
        botEventNotifier.wsConnected(session.getId());
    }

    @Override
    public void handleTextMessage(final WebSocketSession session, final TextMessage message) throws Exception {
        final String s = message.getPayload();
        try {
            Bot bot = BotContainer.getBotBySession(session);

            JSONObject jsonObject = JSONObject.parseObject(s);
            String echo = jsonObject.getString("echo");
            if (Strings.isNotBlank(echo)) {
                bot.putEchoResult(echo,jsonObject);
                log.info("echo响应：{}",s);
                return;
            }
            if(jsonObject.containsKey("retcode") && jsonObject.containsKey("status")){
                log.info("非echo响应：{}",s);
                return;
            }
            eventRouter.route(bot, jsonObject, s);
        }catch (Exception e){
            // 解析失败时没有具体事件对象，用原始payload兜底设置上下文，dblog仍能记录raw_msg
            BaseEvent context = new BaseEvent();
            context.setRawMsg(s);
            try (EventContext.Scope ignored = EventContext.open(context)) {
                DbLog.error(BusinessModuleEnum.BOT_WS,"解析payload异常",e);
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        DbLog.error(BusinessModuleEnum.BOT_WS,"连接异常,sessionId:{}",session.getId(),exception);
        onConnectionLost(session, "WebSocket 连接异常");
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
        DbLog.error(BusinessModuleEnum.BOT_WS,"连接断开,sessionId:{},{}",session.getId(),closeStatus.toString());
        onConnectionLost(session, "WebSocket 连接断开");
    }

    /**
     * 连接断开统一处理：先摘除会话，再判断这个 bot 是否还有其它连接
     * <p>
     * 一个 bot 允许多条连接，只剩最后一条断掉才算掉线，否则 NapCat 多开时会误报。
     */
    private void onConnectionLost(WebSocketSession session, String reason) {
        Bot bot = BotContainer.getBotBySession(session);
        Long botId = bot != null ? bot.getId() : closingBotIds.remove(session.getId());
        BotContainer.removeClient(session);
        if (botId != null && BotContainer.getBotById(botId) != null) {
            DbLog.info(BusinessModuleEnum.BOT_WS, "bot仍有其它连接存活，不发送掉线通知 botId:{}", botId);
            return;
        }
        botEventNotifier.wsClosed(botId, session.getId(), reason);
    }

}
