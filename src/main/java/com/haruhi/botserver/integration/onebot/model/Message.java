package com.haruhi.botserver.integration.onebot.model;

import com.haruhi.botserver.integration.onebot.model.event.BaseEvent;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.StringUtils;
import org.springframework.util.CollectionUtils;

import java.io.Serializable;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 消息事件
 * 文档：https://napneko.github.io/onebot/event#消息事件
 */
@Getter
@Setter
public class Message extends BaseEvent implements Serializable {

    /**
     * group/private，缺省时根据 groupId/userId 推导
     */
    private String messageType;
    /**
     * normal/anonymous/notice 等
     */
    private String subType;
    private Long userId;
    private Long groupId;
    /**
     * 私聊消息接收方id（message_sent 等场景）
     */
    private Long targetId;
    private List<MessageHolder> message;
    private String rawMessage;
    private Sender sender;
    private String messageId;

    public String getMessageType() {
        if (StringUtils.isBlank(messageType)) {
            if (groupId != null) {
                return MessageTypeEnum.group.getType();
            }
            if (userId != null) {
                return MessageTypeEnum.privat.getType();
            }
        }
        return messageType;
    }

    public boolean isGroupMsg(){
        return MessageTypeEnum.group.getType().equals(getMessageType());
    }

    public boolean isPrivateMsg(){
        return MessageTypeEnum.privat.getType().equals(getMessageType());
    }

    public boolean isReplyMsg(){
        if(!CollectionUtils.isEmpty(this.message)){
            return this.message.stream().map(MessageHolder::getType).toList()
                    .contains(MessageHolderTypeEnum.reply.name());
        }
        return false;
    }

    public boolean isPicMsg(){
        return isMsg(MessageHolderTypeEnum.image);
    }

    public boolean isPicMsgOnly(){
        return isOnly(MessageHolderTypeEnum.image);
    }

    public boolean isTextMsg(){
        return isMsg(MessageHolderTypeEnum.text);
    }

    public boolean isTextMsgOnly(){
        return isOnly(MessageHolderTypeEnum.text);
    }

    /**
     * 消息是否「只由文本 + at机器人」组成（顺序不限），且至少有一段非空白文本。
     * 典型场景：群聊里 [at机器人][空格][指令] ，或私聊/群聊的纯文本指令。
     * <p>
     * 通过的情况：
     * <ul>
     *     <li>[text]                     —— 即 isTextMsgOnly()</li>
     *     <li>[at机器人][text]</li>
     *     <li>[text][at机器人][text]</li>
     * </ul>
     * 不通过的情况：[at别人]、[at全体]、[image]、[reply]、[face]、[json] 等任意其它段，
     * 以及「只有 at机器人、没有任何文本」的裸 at（如需放行请用 {@link #isTextOrAtBotMsg(boolean)}）。
     *
     * @return 是否只包含文本与 at 机器人（且含文本）
     */
    public boolean isTextOrAtBotMsg(){
        return isTextOrAtBotMsg(true);
    }

    // 消息类型只能是 text和at 并且@bot
    public boolean isTextAndAtBotMsg(){
        return isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.at) && isAtBot();
    }

    /**
     * @param requireText 是否要求至少存在一段非空白文本；传 false 时「只 at 机器人、无任何内容」也返回 true
     * @see #isTextOrAtBotMsg()
     */
    public boolean isTextOrAtBotMsg(boolean requireText){
        if(CollectionUtils.isEmpty(this.message)){
            return false;
        }
        Long selfId = getSelfId();
        boolean hasText = false;
        for (MessageHolder holder : this.message) {
            if(holder == null || holder.getType() == null){
                return false;
            }
            String type = holder.getType();
            if(MessageHolderTypeEnum.text.name().equals(type)){
                MessageData data = holder.getData();
                if(data != null && StringUtils.isNotBlank(data.getText())){
                    hasText = true;
                }
            }else if(MessageHolderTypeEnum.at.name().equals(type)){
                // at 段必须全是 at 机器人；at 别人、at 全体都不放行
                MessageData data = holder.getData();
                if(selfId == null || data == null || !selfId.toString().equals(data.getQq())){
                    return false;
                }
            }else{
                // image / reply / face / record / video / json / music ...
                return false;
            }
        }
        return hasText || !requireText;
    }

    public boolean isAtMsg(){
        return isMsg(MessageHolderTypeEnum.at);
    }

    public boolean isJsonMsg(){
        return isMsg(MessageHolderTypeEnum.json);
    }

    public boolean isMsg(MessageHolderTypeEnum holderTypeEnum){
        if(!CollectionUtils.isEmpty(this.message)){
            return this.message.stream()
                    .map(MessageHolder::getType)
                    .toList()
                    .contains(holderTypeEnum.name());
        }
        return false;
    }

    /**
     * 消息是否「只由指定的这些消息段类型组成」，且传入的每种类型都至少出现一次（顺序不限）。
     * <p>
     * 两个条件同时满足才返回 true：
     * <ul>
     *     <li>message 中不存在指定类型之外的段（不允许 reply / at / face 等“夹带”）</li>
     *     <li>传入的每种类型都至少出现一次（不要求等量，只要求出现）</li>
     * </ul>
     * 例：{@code isOnly(text, image)} ——
     * [text][image]、[image][text]、[text][image][text] 通过；
     * [text]、[image]、[text][image][face]、[text][at] 均不通过。
     * <p>
     * 传空数组/空集合、含 null 类型、或 message 本身为空时返回 false（视为调用方没有给出有效约束）。
     *
     * @param holderTypeEnums 允许出现的消息段类型，重复项自动去重
     * @return 是否只包含这些类型且每种类型都出现
     */
    public boolean isOnly(MessageHolderTypeEnum... holderTypeEnums){
        if(holderTypeEnums == null || holderTypeEnums.length == 0){
            return false;
        }
        Set<String> allowedTypes = new HashSet<>(holderTypeEnums.length * 2);
        for (MessageHolderTypeEnum holderTypeEnum : holderTypeEnums) {
            if(holderTypeEnum == null){
                return false;
            }
            allowedTypes.add(holderTypeEnum.name());
        }
        return isOnlyTypes(allowedTypes);
    }

    /**
     * @see #isOnly(MessageHolderTypeEnum...)
     */
    public boolean isOnly(Collection<MessageHolderTypeEnum> holderTypeEnums){
        if(CollectionUtils.isEmpty(holderTypeEnums)){
            return false;
        }
        return isOnly(holderTypeEnums.toArray(new MessageHolderTypeEnum[0]));
    }

    public boolean isOnly(MessageHolderTypeEnum holderTypeEnum){
        // 单一类型即「只能包含该类型」，非空 message 下等价于「只包含该类型且至少出现一次」
        return holderTypeEnum != null && isOnly(new MessageHolderTypeEnum[]{holderTypeEnum});
    }

    /**
     * @param allowedTypes 非空校验已在调用方完成
     */
    private boolean isOnlyTypes(Set<String> allowedTypes){
        if(CollectionUtils.isEmpty(this.message)){
            return false;
        }
        Set<String> foundTypes = new HashSet<>(allowedTypes.size() * 2);
        for (MessageHolder holder : this.message) {
            if(holder == null || holder.getType() == null){
                return false;
            }
            String type = holder.getType();
            if(!allowedTypes.contains(type)){
                return false;
            }
            foundTypes.add(type);
        }
        // foundTypes 必然是 allowedTypes 的子集，size 相等即每种指定类型都出现过
        return foundTypes.size() == allowedTypes.size();
    }

    public boolean isSelfMsg(){
        return userId != null && userId.equals(getSelfId());
    }
    /**
     * 用户at 机器人
     * @return
     */
    public boolean isAtBot(){
        return isAtQQ(String.valueOf(getSelfId()));
    }

    /**
     * 用户at用户自己
     * @return
     */
    public boolean isAtSelf(){
        return isAtQQ(String.valueOf(this.userId));
    }

    public boolean isAtQQ(String qq){
        return getAtQQs().contains(qq);
    }

    public List<String> getTexts(){
        if (isTextMsg()) {
            return this.message.stream().filter(e -> MessageHolderTypeEnum.text.name().equals(e.getType()))
                    .map(MessageHolder::getData)
                    .map(MessageData::getText)
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    /**
     * 取文本段。
     * <p>
     * index >= 0 时取第 index 个 text 段（从 0 开始，只数 text 段，跳过 at/reply/image 等）；
     * index < 0 时把全部 text 段按原顺序拼成一个字符串。
     * 没有 text 段、或 index 超出范围时返回 null。
     * <p>
     * 直接遍历 message 单次扫描，不做中间 List 拷贝，也不用异常来控制越界分支。
     *
     * @param index 段下标，负数表示拼接
     * @return 对应文本；不存在时 null
     */
    public String getText(int index){
        if(CollectionUtils.isEmpty(this.message)){
            return null;
        }
        if(index < 0){
            // sb 非空即代表至少存在一个 text 段
            StringBuilder sb = null;
            for (MessageHolder holder : this.message) {
                if(holder == null || !MessageHolderTypeEnum.text.name().equals(holder.getType())){
                    continue;
                }
                if(sb == null){
                    sb = new StringBuilder(32);
                }
                MessageData data = holder.getData();
                if(data != null && data.getText() != null){
                    sb.append(data.getText());
                }
            }
            return sb == null ? null : sb.toString();
        }
        int current = 0;
        for (MessageHolder holder : this.message) {
            if(holder == null || !MessageHolderTypeEnum.text.name().equals(holder.getType())){
                continue;
            }
            if(current == index){
                MessageData data = holder.getData();
                return data == null ? null : data.getText();
            }
            current++;
        }
        return null;
    }

    public List<String> getPicUrls(){
        if(isPicMsg()){
            return this.message.stream().filter(e -> MessageHolderTypeEnum.image.name().equals(e.getType()))
                    .map(MessageHolder::getData)
                    .map(MessageData::getUrl)
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    public List<String> getJsons(){
        if(isJsonMsg()){
            return this.message.stream().filter(e -> MessageHolderTypeEnum.json.name().equals(e.getType()))
                    .map(MessageHolder::getData)
                    .map(MessageData::getData)
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    public List<MessageData> getPicMessageData(){
        if(isPicMsg()){
            return this.message.stream().filter(e -> MessageHolderTypeEnum.image.name().equals(e.getType()))
                    .map(MessageHolder::getData)
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    public List<String> getReplyMsgIds(){
        if(isReplyMsg()){
            return this.message.stream().filter(e -> MessageHolderTypeEnum.reply.name().equals(e.getType()))
                    .map(MessageHolder::getData)
                    .map(MessageData::getId)
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    public List<String> getAtQQs(){
        if(isAtMsg()){
            return this.message.stream().filter(e -> MessageHolderTypeEnum.at.name().equals(e.getType()))
                    .map(MessageHolder::getData)
                    .map(MessageData::getQq)
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }
}
