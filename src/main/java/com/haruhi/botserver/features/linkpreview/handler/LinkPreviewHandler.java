package com.haruhi.botserver.features.linkpreview.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.configuration.metadata.ConfigKey;

import cn.hutool.core.io.unit.DataSizeUtil;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.features.torrent.client.model.whatslink.AnalysisMagnetLinkResp;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.Sender;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import com.haruhi.botserver.shared.util.LinkUtil;
import com.haruhi.botserver.shared.util.StringUtil;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;

@Component
@Slf4j
public class LinkPreviewHandler implements IAllMessageHandler {


    @Override
    public int weight() {
        return HandlerWeightEnum.W_210.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_210.getName();
    }


    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return LinkUtil.isValidMagnetLink(message.getText(-1));
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        String link = StringUtil.stripInvisible(message.getText(-1));
        handle(bot, message, link);
        return true;
    }

    private void handle(Bot bot, Message message, String link) {
        AnalysisMagnetLinkResp resp = request(link);
        if(resp == null || resp.getCount() == null || resp.getCount() == 0){
            send(bot, message, "磁力未解析出结果\n"+link);
            return;
        }
        if(StringUtils.isNotBlank(resp.getError())){
            send(bot, message, "磁力解析异常\n"+resp.getError());
            return;
        }
        send(bot, message, formatterResp(resp));
    }

    private void send(Bot bot, Message message, String text) {
        if (message.isGroupMsg()) {
            ForwardMsgItem item = ForwardMsgItem.instance(message.getUserId(), resolveNickname(bot, message),
                    MessageHolder.instanceText(text));
            bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    Collections.singletonList(item));
            return;
        }
        bot.sendPrivateMessage(message.getUserId(), MessageHolder.instanceText(text));
    }

    private String resolveNickname(Bot bot, Message message) {
        Sender sender = message.getSender();
        if (sender != null) {
            String name = StringUtils.defaultIfBlank(sender.getCard(), sender.getNickname());
            if (StringUtils.isNotBlank(name)) {
                return name;
            }
        }
        return bot.getBotName();
    }

    private String formatterResp(AnalysisMagnetLinkResp resp){
        StringBuilder stringBuilder = new StringBuilder();

        stringBuilder.append(resp.getName()).append("\n")
                .append("类型：").append(resp.getFileType()).append("\n")
                .append("文件数量：").append(resp.getCount());
        if(resp.getSize() != null){
            String size = DataSizeUtil.format(resp.getSize());
            stringBuilder.append("\n").append("总大小：").append(size);
        }
        if (!CollectionUtils.isEmpty(resp.getScreenshots())) {
            List<String> collect = resp.getScreenshots().stream().map(AnalysisMagnetLinkResp.Screenshots::getScreenshot).collect(Collectors.toList());
            String join = StringUtils.join(collect, "\n");
            stringBuilder.append("\n预览图链接：\n").append(join);
        }
        return stringBuilder.toString();
    }

    private AnalysisMagnetLinkResp request(String link){
        HashMap<String, Object> urlParam = new HashMap<>();
        urlParam.put("url",link);
        String s = HttpClientUtil.buildUrlWithQuery(Configs.getStr(ConfigKey.URL_CONF_WHATS_LINK), urlParam);
        try {
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(s))
                    .timeout(Duration.ofMillis(6000))
                    .header("User-Agent", HttpClientUtil.USER_AGENT)
                    .GET()
                    .build();
            return JSONObject.parseObject(HttpClientUtil.sendString(httpRequest).body(), AnalysisMagnetLinkResp.class);
        }catch (Exception e){
            log.error("预览磁力异常 {}",link,e);
            return null;
        }
    }

}
