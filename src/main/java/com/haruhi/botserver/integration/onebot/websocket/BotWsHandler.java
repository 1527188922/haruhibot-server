package com.haruhi.botserver.integration.onebot.websocket;

import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.bot.session.BotContainer;

import com.alibaba.fastjson.JSONObject;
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

    public void stop(){
        botWsState.stop();
        BotContainer.removeAllClient();
    }
    public void start(){
        botWsState.start();
    }

    @Override
    public void afterConnectionEstablished(final WebSocketSession session) throws Exception {
        BotContainer.add(null,session);
        DbLog.info(BusinessModuleEnum.BOT_WS,
                "客户端连接成功,sessionId:{}，客户端数量：{}", session.getId(),BotContainer.getConnections());
    }

    @Override
    public void handleTextMessage(final WebSocketSession session, final TextMessage message) throws Exception {
        final String s = message.getPayload();
        DbLog.debug(BusinessModuleEnum.BOT_WS,"[ws server]收到消息 length:{}",s.length());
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
            BaseEvent previous = EventContext.get();
            EventContext.set(context);
            try {
                DbLog.error(BusinessModuleEnum.BOT_WS,"解析payload异常",e);
            } finally {
                EventContext.set(previous);
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        DbLog.error(BusinessModuleEnum.BOT_WS,"连接异常,sessionId:{}",session.getId(),exception);
        BotContainer.removeClient(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
        DbLog.error(BusinessModuleEnum.BOT_WS,"连接断开,sessionId:{},{}",session.getId(),closeStatus.toString());
        BotContainer.removeClient(session);
    }

}
