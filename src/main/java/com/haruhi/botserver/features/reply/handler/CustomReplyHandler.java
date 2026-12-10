package com.haruhi.botserver.features.reply.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.MessageHolderTypeEnum;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.shared.util.CommonUtil;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自定义回复
 */
@Slf4j
@Component
public class CustomReplyHandler implements IAllMessageHandler {

    /**
     * 自定义回复目前只支持这四种消息类型，其余类型(cqType)视为脏数据
     */
    private static final Set<MessageHolderTypeEnum> SUPPORTED_TYPES = EnumSet.of(
            MessageHolderTypeEnum.text,
            MessageHolderTypeEnum.image,
            MessageHolderTypeEnum.video,
            MessageHolderTypeEnum.record);

    @Override
    public int weight() {
        return HandlerWeightEnum.W_180.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_180.getName();
    }

    private final static Map<String, List<CustomReplySqlite>> cache = new HashMap<>();
    public static void putAllCache(Map<String, List<CustomReplySqlite>> other){
        cache.putAll(other);
    }

    public static void clearCache(){
        cache.clear();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        if (cache.isEmpty()) {
            return false;
        }

        // 这里先放行「纯文本」以及「at机器人+文本」，具体是否 @机器人 由每一行数据的 atBotMode 决定
        if((message.isPrivateMsg() && message.isTextMsgOnly())
                || (message.isGroupMsg() && (message.isTextMsgOnly() || message.isTextAndAtBotMsg()))){
            List<CustomReplySqlite> replyList = null;
            for (Map.Entry<String, List<CustomReplySqlite>> item : cache.entrySet()) {
                if (message.getText(0).trim().matches(item.getKey())) {
                    replyList = item.getValue();
                    break;
                }
            }
            if(CollectionUtils.isEmpty(replyList)){
                return false;
            }

            CustomReplySqlite customReply = replyList.size() == 1 ? replyList.getFirst()
                    : replyList.get(CommonUtil.randomInt(0, replyList.size() - 1));

            boolean pass = customReply.pass(message.getMessageType(),
                    message.getGroupId() == null ? null : String.valueOf(message.getGroupId()));
            if(!pass){
                return false;
            }
            if(!atBotPass(message, customReply)){
                return false;
            }

            handle(bot, message, customReply);
            return true;
        }

        return false;
    }

    /**
     * 按每行配置校验 @机器人 条件，私聊没有 at 概念，三种状态都放行
     */
    private boolean atBotPass(Message message, CustomReplySqlite customReply){
        if(!message.isGroupMsg()){
            return true;
        }
        boolean atBot = message.isAtBot();
        return switch (customReply.atBotMode()){
            case required -> atBot;
            case optional -> true;
            case forbidden -> !atBot;
        };
    }

    private void handle(Bot bot, Message message, CustomReplySqlite customReply){
        MessageHolderTypeEnum holderType = getHolderType(customReply.getCqType());
        if(holderType == null){
            log.error("自定义回复中，cqType不受支持 目前仅支持 text/image/video/record {}", JSONObject.toJSONString(customReply));
            return;
        }

        List<MessageHolder> messageHolders = buildMessageHolders(customReply, holderType);
        if(CollectionUtils.isEmpty(messageHolders)){
            return;
        }

        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), messageHolders);
    }

    /**
     * cqType -> 消息段类型
     * @param cqType 历史字段名沿用 cq_type，取值等价于 {@link MessageHolderTypeEnum}；
     *               为空时按 text 处理（旧版本用 is_text 标记文本，没有写 cq_type）
     * @return 不受支持的类型返回 null
     */
    private MessageHolderTypeEnum getHolderType(String cqType){
        if(StringUtils.isBlank(cqType)){
            return MessageHolderTypeEnum.text;
        }
        String type = cqType.trim();
        for (MessageHolderTypeEnum holderType : MessageHolderTypeEnum.values()) {
            if(holderType.name().equalsIgnoreCase(type)){
                return SUPPORTED_TYPES.contains(holderType) ? holderType : null;
            }
        }
        return null;
    }

    private List<MessageHolder> buildMessageHolders(CustomReplySqlite customReply, MessageHolderTypeEnum holderType){
        if(MessageHolderTypeEnum.text == holderType){
            if(StringUtils.isBlank(customReply.getReply())){
                log.error("text类型自定义回复中，reply为空 {}", JSONObject.toJSONString(customReply));
                return null;
            }
            return MessageHolder.instanceText(customReply.getReply());
        }

        String file = customReply.getFile();
        if(StringUtils.isBlank(file)){
            log.error("{}类型自定义回复中，relativePath和url都为空 {}", holderType.name(), JSONObject.toJSONString(customReply));
            return null;
        }

        MessageHolder messageHolder = switch (holderType){
            case image -> MessageHolder.instanceImage(file);
            case video -> MessageHolder.instanceVideo(file);
            case record -> MessageHolder.instanceRecord(file);
            default -> null;
        };
        return messageHolder == null ? null : List.of(messageHolder);
    }

}
