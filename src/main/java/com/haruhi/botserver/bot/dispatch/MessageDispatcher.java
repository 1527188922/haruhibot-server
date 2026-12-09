package com.haruhi.botserver.bot.dispatch;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.handler.IMessageHandler;
import com.haruhi.botserver.bot.handler.IPrivateMessageHandler;
import com.haruhi.botserver.bootstrap.ApplicationContextProvider;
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
 * 消息将通过这个类分发给所有实现了接口 IMessageEventType 的类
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

            printHandler();
            log.info("加载了{}个消息处理类",container.size());
        }
    }

    public void printHandler(){
        container.forEach(e -> log.info(e.print()));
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

    /**
     * 对外提供的添加处理类的方法
     * 添加对象必须是IOC容器中存在的对象
     * @param clazz 类模板对象 同一个类的模板对象必为唯一
     * @param <T>
     */
    public <T extends IMessageHandler> void attach(Class<T> clazz){
        T handler = ApplicationContextProvider.getBean(clazz);
        if(handler instanceof IAllMessageHandler){
            if (!groupContainer.contains(handler)) {
                groupContainer.add(handler);
            }
            if (!privateContainer.contains(handler)) {
                privateContainer.add(handler);
            }
        }else if(handler instanceof IPrivateMessageHandler){
            if (!privateContainer.contains(handler)) {
                privateContainer.add(handler);
            }
        }else if (handler instanceof IGroupMessageHandler){
            if (!groupContainer.contains(handler)) {
                groupContainer.add(handler);
            }
        }
    }

    /**
     * 用于从容器中删除消息处理类
     * 可以实现禁用某命令/功能
     * 删除对象必须是IOC容器中存在的对象
     * @param clazz
     * @param <T>
     */
    public <T extends IMessageHandler> void detach(Class<T> clazz){
        T handler = ApplicationContextProvider.getBean(clazz);
        if(handler instanceof IAllMessageHandler){
            groupContainer.remove(handler);
            privateContainer.remove(handler);
        }else if(handler instanceof IPrivateMessageHandler){
            privateContainer.remove(handler);
        }else if (handler instanceof IGroupMessageHandler){
            groupContainer.remove(handler);
        }
    }

    public void onEvent(Bot bot, Message message){
        if (CollectionUtils.isEmpty(container)) {
            return;
        }
        if (message.isGroupMsg()) {
            executeGroupMessageHandler(groupContainer,bot,message);
        } else if (message.isPrivateMsg()) {
            executePrivateMessageHandler(privateContainer,bot,message);
        } else {
            log.warn("未知message_type：{}，rawMessage：{}", message.getMessageType(), message.getRawMessage());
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
                        printLog(element.getClass().getSimpleName()+".onMessage","群",message);
                        break;
                    }
                } else if(element instanceof IGroupMessageHandler handler){
                    if (handler.onGroup(bot, message)) {
                        printLog(element.getClass().getSimpleName()+".onGroup","群",message);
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
                        printLog(element.getClass().getSimpleName()+".onMessage","私",message);
                        break;
                    }
                } else if (element instanceof IPrivateMessageHandler handler) {
                    if (handler.onPrivate(bot, message)) {
                        printLog(element.getClass().getSimpleName()+".onPrivate","私",message);
                        break;
                    }
                }
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.MSG_HANDLE, "处理私聊消息异常 handler：{}",
                        element.getClass().getSimpleName(), e);
            }
        }
    }

    private void printLog(String fnName,String messageType, Message message){
        log.info("[触发Handler][{}][{}] {}",
                messageType, fnName, message.getRawMessage());
    }

    /**
     * 是否跳过当前handler：先做配置/权限准入判断，再做事件级防抖判断
     *
     * @param handler 处理器
     * @param message 本次消息事件
     * @return true:跳过当前handler不执行
     */
    private boolean skip(IMessageHandler handler, Message message){
        if (toContinue(handler, message)) {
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

    /**
     * 查找处理类
     * @param fun 可以是name也可以是id(weight)
     * @return
     */
    public IMessageHandler findHandler(String fun){
        Integer funId;
        IMessageHandler messageEventType;
        try {
            funId = Integer.valueOf(fun);
            messageEventType = findHandlerByWeight(funId);
        }catch (Exception e){
            messageEventType = findHandlerByName(fun);
        }
        return messageEventType;
    }
    private IMessageHandler findHandlerByName(String funName){
        for (IMessageHandler handler : container) {
            if(handler.funName().equals(funName)){
                return handler;
            }
        }
        return null;
    }
    private IMessageHandler findHandlerByWeight(int weight){
        for (IMessageHandler handler : container) {
            if(handler.weight() == (weight)){
                return handler;
            }
        }
        return null;
    }

    /**
     * 判断当前功能是否存在
     * 不存在表示全局禁用中
     * @param tClass
     * @param <T>
     * @return
     */
    public <T extends IMessageHandler> boolean exist(Class<T> tClass){
        T bean = ApplicationContextProvider.getBean(tClass);
        return groupContainer.contains(bean) || privateContainer.contains(bean);
    }
}
