package com.haruhi.botserver.features.reply.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.MessageHolderTypeEnum;
import com.haruhi.botserver.features.reply.model.AtBotModeEnum;
import com.haruhi.botserver.features.reply.model.CustomReplyTypeEnum;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.shared.util.CommonUtil;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 自定义回复
 * <p>
 * 原来的「捏」「骂我」这类硬编码 handler 已经合并到这里：它们的本质都是
 * 「一句文本 → 随机挑一条内容」，现在只是库里的若干行数据。
 */
@Slf4j
@Component
public class CustomReplyHandler implements IAllMessageHandler {

    @Autowired
    private WebResourceConfig webResourceConfig;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_180.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_180.getName();
    }

    /**
     * regex -> 同组的回复列表（多条即随机取一条）
     * <p>
     * 管理端保存后会整体替换这个快照：读线程（bot 消息线程）只读当前引用，
     * 不会看到"清空到一半"的中间状态，也不会出现迭代时的 ConcurrentModificationException。
     */
    private static volatile Map<String, List<CustomReplySqlite>> cache = Collections.emptyMap();

    /**
     * 是否配置了「不要求@机器人」的数据（optional / forbidden）。
     * <p>
     * 没有这类配置时，群里没 @机器人 的纯文本消息可以直接跳过，不必逐条去跑正则匹配。
     */
    private static volatile boolean hasNoAtRequiredReply = false;

    /**
     * 整体替换缓存快照（不是合并）：删空之后缓存也必须为空
     */
    public static void replaceCache(Map<String, List<CustomReplySqlite>> other){
        if(other == null || other.isEmpty()){
            cache = Collections.emptyMap();
            hasNoAtRequiredReply = false;
            return;
        }
        cache = Map.copyOf(other);
        hasNoAtRequiredReply = other.values().stream()
                .flatMap(List::stream)
                .anyMatch(reply -> AtBotModeEnum.required != reply.atBotMode());
    }

    public static void clearCache(){
        cache = Collections.emptyMap();
        hasNoAtRequiredReply = false;
    }

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        if (cache.isEmpty()) {
            return false;
        }
        // 群里没 @机器人 的消息，只有在存在「不要求@」的配置时才有必要往下走
        if (message.isGroupMsg() && !message.isAtBot() && !hasNoAtRequiredReply) {
            return false;
        }
        return admits(message);
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        if (admits(message)) {
            List<CustomReplySqlite> replyList = null;
            String lowerCase = message.getText(-1).trim().toLowerCase();
            for (Map.Entry<String, List<CustomReplySqlite>> item : cache.entrySet()) {
                if (lowerCase.matches(item.getKey())) {
                    replyList = item.getValue();
                    break;
                }
            }
            if(CollectionUtils.isEmpty(replyList)){
                return false;
            }

            // 先按「触发范围 + @要求」过滤再随机：同一组里可能混着不同配置，
            // 先随机再校验会让命中的那条被筛掉时整组都不回复
            String groupId = message.getGroupId() == null ? null : String.valueOf(message.getGroupId());
            List<CustomReplySqlite> candidates = replyList.stream()
                    .filter(reply -> reply.pass(message.getMessageType(), groupId))
                    .filter(reply -> atBotPass(message, reply))
                    .toList();
            if(candidates.isEmpty()){
                return false;
            }

            CustomReplySqlite customReply = candidates.size() == 1 ? candidates.getFirst()
                    : candidates.get(CommonUtil.randomInt(0, candidates.size() - 1));

            handle(bot, message, customReply);
            return true;
        }

        return false;
    }

    /**
     * 入口形状：私聊纯文本、群纯文本、群「文本 + at」。
     * <p>
     * at 的对象这里不限定：可能是机器人、别人，也可能是全体。
     * 「到底算不算命中」交给每条数据的 {@code at_bot_mode} 判断
     * （required 要 @机器人、atAny 要 @任意人、forbidden 要求没有任何 at）。
     */
    boolean admits(Message message){
        if(message.isPrivateMsg()){
            return message.isTextMsgOnly();
        }
        if(!message.isGroupMsg()){
            return false;
        }
        return message.isTextMsgOnly() || message.isTextWithAnyAtMsg();
    }

    /**
     * 按每行配置校验 @ 条件，私聊没有 at 概念，四种状态都放行
     */
    boolean atBotPass(Message message, CustomReplySqlite customReply){
        if(!message.isGroupMsg()){
            return true;
        }
        boolean atBot = message.isAtBot();
        boolean atAny = message.isAtMsg() && !message.isAtSelf();
        return switch (customReply.atBotMode()){
            case required -> atBot;
            case optional -> true;
            // 必须是「at 了某个人」，@机器人 / @别人 / @全体都算，但不能是发送者自己（与旧的「捏」一致）
            case atAny -> atAny;
            // 收紧成「不能有任何 at 段」：入口放开 @别人 之后，这类回复仍然只吃纯文本
            case forbidden -> !message.isAtMsg();
        };
    }

    private void handle(Bot bot, Message message, CustomReplySqlite customReply){
        // cq_type 为空按 text 处理（旧版本用 is_text 标记文本，没有写 cq_type）
        CustomReplyTypeEnum replyType = CustomReplyTypeEnum.parse(customReply.getCqType());
        if(replyType == null){
            log.error("自定义回复中，cqType不受支持 目前仅支持 {} {}", CustomReplyTypeEnum.names(), JSONObject.toJSONString(customReply));
            return;
        }
        MessageHolderTypeEnum holderType = replyType.getHolderType();

        List<MessageHolder> messageHolders = buildMessageHolders(customReply, holderType);
        if(CollectionUtils.isEmpty(messageHolders)){
            return;
        }

        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), messageHolders);
    }

    /**
     * 媒体文件地址。
     * <p>
     * qq 客户端和 bot 在同一台机器上时直接发本地路径；不是同一台机器就发 http 静态资源地址
     * （{@code WebServletConfig} 把程序目录 {@code /**} 映射出去了），否则对方根本读不到这个文件。
     */
    String resolveFile(CustomReplySqlite customReply){
        String relativePath = customReply.relativePath();
        if(relativePath == null){
            return customReply.getUrl();
        }
        if(Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)){
            return "file:///" + customReply.getAbsolutePath();
        }
        // 相对路径固定用 '/' 分隔，存库时就是按这个约定写的
        return webResourceConfig.webCustomReplyPath() + "/" + relativePath.replace(File.separatorChar, '/');
    }

    private List<MessageHolder> buildMessageHolders(CustomReplySqlite customReply, MessageHolderTypeEnum holderType){
        if(MessageHolderTypeEnum.text == holderType){
            if(StringUtils.isBlank(customReply.getReply())){
                log.error("text类型自定义回复中，reply为空 {}", JSONObject.toJSONString(customReply));
                return null;
            }
            return MessageHolder.instanceText(customReply.getReply());
        }

        String file = resolveFile(customReply);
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
