package com.haruhi.botserver.bot.dispatch;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.handler.IMessageHandler;
import com.haruhi.botserver.bot.handler.IPrivateMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 普通消息分发器
 * 收到群聊 私聊消息时
 * 消息将通过这个类分发给所有实现了接口 IMessageHandler 的类
 * <p>
 * 每个处理器依次经过：环境级准入（toContinue）→ support（处理器是否感兴趣）→ 防抖 → onXxx 处理
 */
@Slf4j
@Component
public class MessageDispatcher {

    private final DebounceSupport debounceSupport;

    public MessageDispatcher(Map<String, IMessageHandler> map, DebounceSupport debounceSupport) {
        this.debounceSupport = debounceSupport;
        loadHandlers(map);
    }

    @Getter
    private final List<IMessageHandler> container = new CopyOnWriteArrayList<>();
    private final List<IMessageHandler> groupContainer = new CopyOnWriteArrayList<>();
    private final List<IMessageHandler> privateContainer = new CopyOnWriteArrayList<>();

    private void loadHandlers(Map<String, IMessageHandler> messageHandlerMap){
        if (messageHandlerMap != null && !messageHandlerMap.isEmpty()) {
            log.info("加载消息处理类...");
            container.addAll(messageHandlerMap.values());
            checkWeight();
            sortByWeight(container);
            groupContainer.addAll(container.stream().filter(e -> e instanceof IGroupMessageHandler || e instanceof IAllMessageHandler).toList());
            privateContainer.addAll(container.stream().filter(e -> e instanceof IPrivateMessageHandler || e instanceof IAllMessageHandler).toList());

            container.forEach(e -> log.info("{} {}", e.print(), e.getClass().getSimpleName()));
            log.info("加载了{}个消息处理类",container.size());
        }
    }

    private void checkWeight(){
        List<Integer> weights = container.stream().map(IMessageHandler::weight).toList();
        Set<Integer> weightSet = new HashSet<>(weights);
        if(weightSet.size() != weights.size()){
            throw new RuntimeException("Duplicate weight appear");
        }
    }

    /**
     * 根据权重排序
     * 降序
     * @return
     */
    public void sortByWeight(List<IMessageHandler> list){
        List<IMessageHandler> collect = list.stream().sorted(Comparator.comparing(IMessageHandler::weight).reversed()).toList();
        list.clear();
        list.addAll(collect);
    }

    public void onEvent(Bot bot, Message message){
        if (CollectionUtils.isEmpty(container)) {
            return;
        }
        if (message.isGroupMsg()) {
            executeGroupMessageHandler(groupContainer, bot, message);
        } else if (message.isPrivateMsg()) {
            executePrivateMessageHandler(privateContainer, bot, message);
        } else {
            DbLog.warn(BusinessModuleEnum.MSG_HANDLE,"未知message_type：{}", message.getMessageType());
        }
    }

    private void executeGroupMessageHandler(List<IMessageHandler> handlers, Bot bot, Message message){
        if(CollectionUtils.isEmpty(handlers)){
            return;
        }
        for (IMessageHandler element : handlers) {
            try {
                if (skip(element, message)) {
                    continue;
                }
                if (element instanceof IAllMessageHandler handler) {
                    if (handler.onMessage(bot, message)) {
                        printLog(element.getClass().getSimpleName()+".onMessage","群");
                        break;
                    }
                } else if(element instanceof IGroupMessageHandler handler){
                    if (handler.onGroup(bot, message)) {
                        printLog(element.getClass().getSimpleName()+".onGroup","群");
                        break;
                    }
                }
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.MSG_HANDLE, "处理群消息异常 handler：{}",
                        element.getClass().getSimpleName(), e);
                break;
            }
        }
    }


    private void executePrivateMessageHandler(List<IMessageHandler> handlers, Bot bot, Message message){
        if(CollectionUtils.isEmpty(handlers)){
           return;
        }
        for (IMessageHandler element : handlers) {
            try {
                if (skip(element, message)) {
                    continue;
                }
                if (element instanceof IAllMessageHandler handler) {
                    if (handler.onMessage(bot, message)) {
                        printLog(element.getClass().getSimpleName()+".onMessage","私");
                        break;
                    }
                } else if (element instanceof IPrivateMessageHandler handler) {
                    if (handler.onPrivate(bot, message)) {
                        printLog(element.getClass().getSimpleName()+".onPrivate","私");
                        break;
                    }
                }
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.MSG_HANDLE, "处理私聊消息异常 handler：{}",
                        element.getClass().getSimpleName(), e);
            }
        }
    }

    private void printLog(String fnName,String messageType){
        DbLog.info(BusinessModuleEnum.MSG_HANDLE,"[触发Handler][{}][{}]", messageType, fnName);
    }

    /**
     * 是否跳过当前handler：先做环境级准入，再问处理器是否感兴趣，最后做事件级防抖
     * <p>
     * 防抖放在 support 之后：处理器不感兴趣的消息不占防抖 key，避免把窗口浪费在不会处理的重复消息上
     *
     * @param handler 处理器
     * @param message 本次消息事件
     * @return true:跳过当前handler不执行
     */
    private boolean skip(IMessageHandler handler, Message message){
        if (toContinue(handler, message)) {
            return true;
        }
        if (!handler.support(message)) {
            return true;
        }
        if (debounceSupport.isDebounced(handler, message)) {
            log.info("【触发防抖】消息事件重复，已忽略 handler：{}",
                    handler.getClass().getSimpleName());
            return true;
        }
        return false;
    }

    /**
     * 环境级准入：与具体处理器无关的公共限制
     *
     * @param handler
     * @param message
     * @return true:跳过当前handler不执行
     */
    private boolean toContinue(IMessageHandler handler, Message message){
        if(message.isSelfMsg() && !handler.handleSelfMsg()){
            // 机器人self消息 且 handler类不处理self消息
            return true;
        }

        if (message.isGroupMsg()) {
            List<Long> accessGroups = Configs.getList(ConfigKey.BOT_ACCESS_GROUP, Long.class, Collections.emptyList());
            if(CollectionUtils.isNotEmpty(accessGroups)
                    && !accessGroups.contains(message.getGroupId())
                    && !handler.bypassGroupRestrictions()){
                return true;
            }

            boolean disableGroup = Configs.getBool(ConfigKey.BOT_SWITCH_DISABLE_GROUP, false);
            if(disableGroup
                    && !handler.bypassGroupRestrictions()){
                // 本次为群消息 且开了禁用群功能 则只让聊天记录保存handler类生效
                return true;
            }
        }
        return false;
    }
}
