package com.haruhi.botserver.bot.handler;

import com.haruhi.botserver.integration.onebot.model.Message;

/**
 * 这是一个事件类型的顶级接口
 * 普通消息处理类都实现这个接口
 */
public interface IMessageHandler {
    /** Background processing may opt out of group command restrictions. */
    default boolean bypassGroupRestrictions() {
        return false;
    }

    /**
     * 是否对该消息感兴趣，由 MessageDispatcher 在防抖判定之前调用
     * <p>
     * 约定：
     * <ul>
     *     <li>纯判定：允许读配置与内存快照，禁止发消息、查库、写缓存、占锁（KeyedGate）等副作用</li>
     *     <li>只搬运 onMessage 里已有的提前返回条件，不得新增或收紧判断，否则会改变处理行为</li>
     *     <li>返回 false 时该处理类本次完全不参与：不会执行 onMessage，也不会消耗防抖窗口</li>
     *     <li>环境级限制（自身消息、可访问群、禁用群）仍由分发器前置处理，不要搬到这里</li>
     *     <li>实现 {@link IDebounceable} 且防抖 key 为发送者维度的类，support 必须是「一定会处理」的充分条件</li>
     * </ul>
     *
     * @param message 本次消息事件
     * @return true 表示继续走防抖与处理，默认 true
     */
    default boolean support(Message message) {
        return true;
    }

    /**
     * 权重
     * 值越大 优先匹配
     * @return
     */
    int weight();

    String funName();

    default String print(){
        return weight() + "-" + funName();
    }

    /**
     * 是否处理机器人自身消息
     * true：处理
     * 默认不处理：false
     * @return
     */
    default boolean handleSelfMsg(){
        return false;
    }
}
