package com.haruhi.botserver.features.ai.handler;

import com.haruhi.botserver.bot.handler.DebounceParam;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.bot.handler.IDebounceable;
import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import com.haruhi.botserver.integration.onebot.model.CqCodeTypeEnum;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.features.ai.client.model.qingyunke.ChatResp;
import com.haruhi.botserver.features.ai.service.AiScopeService;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.bot.session.Bot;
import com.simplerobot.modules.utils.KQCodeUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 任何命令都没有匹配到
 * 并且群里at了机器人或者给机器人发私聊
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QingyunkeChatHandler implements IAllMessageHandler, IDebounceable<Message> {

    /**
     * 防抖窗口（毫秒）
     */
    private static final long DEBOUNCE_WINDOW_MILLIS = 1000L;

    private final AiScopeService aiScopeService;


    @Override
    public boolean support(Message message) {
        // AI 启用范围内由 DeepSeekChatHandler 接管，青云客不再抢话
        if (aiScopeService.enabled(message)) {
            return false;
        }
        if (!Configs.getBool(ConfigKey.BOT_SWITCH_QINGYUNKE_CHAT, false)) {
            return false;
        }
        // 群里必须 at 了机器人且带文本；私聊只接纯文本，避免抢走图片/json 消息
        return (message.isGroupMsg() && message.isTextAndAtBotMsg())
                || (message.isPrivateMsg() && message.isTextMsgOnly());
    }

    @Override
    public DebounceParam debounceParam(Message event) {
        // support 已限定只处理群/私聊文本消息，这里只按发送者维度组装 key，同一人窗口内只回一次
        // 群消息：群号:用户号:机器人号
        // 私聊：用户号:机器人号
        String key = event.isGroupMsg()
                ? event.getGroupId() + ":" + event.getUserId() + ":" + event.getSelfId()
                : event.getUserId() + ":" + event.getSelfId();
        return new DebounceParam(key, DEBOUNCE_WINDOW_MILLIS);
    }


    @Override
    public int weight() {
        return HandlerWeightEnum.W_160.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_160.getName();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        handle(bot, message);
        return true;
    }

    private void handle(Bot bot, Message message) {
        Map<String, Object> urlParam = new HashMap<>(3);
        urlParam.put("key","free");
        urlParam.put("appid",0);
        urlParam.put("msg",message.getText(-1));

        String s = HttpClientUtil.buildUrlWithQuery(Configs.getStr(ConfigKey.URL_CONF_QINGYUNKE_AI_CHAT), urlParam);
        try {
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(s))
                    .timeout(Duration.ofMillis(8000))
                    .header("User-Agent", HttpClientUtil.USER_AGENT)
                    .GET()
                    .build();
            String body = HttpClientUtil.sendString(httpRequest).body();
            if (StringUtils.isBlank(body)) {
                return;
            }
            ChatResp chatResp = JSONObject.parseObject(body, ChatResp.class);
            if(chatResp != null){
                String content = chatResp.getContent();
                if(content != null){
                    bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),processContent(content, bot.getBotName()),false);
                }
            }
        }catch (Exception e){
            DbLog.error(BusinessModuleEnum.MSG_HANDLE,"青云客api请求异常",e);
        }
    }

    private static String reg ="(?<=\\{face:)[0-9]*(?=\\})";
    private static String regex = ".*\\{face:.*\\}.*";
    private String processContent(String content, String botname){
        content = content.replace("{br}", "\n").replace("菲菲", botname).replace("&quot;","“");
        if(!content.matches(regex)){
            return content;
        }
        Pattern pattern = Pattern.compile(reg);
        Matcher matcher = pattern.matcher(content);
        List<String> matchStrs = new ArrayList<>();

        while (matcher.find()) {
            matchStrs.add(matcher.group());
        }
        KQCodeUtils instance = KQCodeUtils.getInstance();
        for (int i = 0; i < matchStrs.size(); i++) {
            String id = matchStrs.get(i);
            String face = instance.toCq(CqCodeTypeEnum.face.getType(), "id="+id);
            content = content.replace("{face:" + id + "}", face);
        }
        return content;
    }

}
