package com.haruhi.botserver.bot.flow;

/**
 * 同一条会话的并发策略。
 */
public enum ConcurrencyMode {

    /**
     * 引擎不加锁，动作在分发线程上直接执行。
     * <p>
     * 默认值：多数流程动作很轻（发一句话、改个状态），加锁纯属自找麻烦；
     * 而且像搜图这种几十秒的长任务一旦占住会话，同一用户期间发的消息会全部被判"忙"。
     */
    NONE,

    /**
     * 用 {@code KeyedGate} 按会话 key 串行，抢不到锁立刻放弃本次处理。
     * 适合动作会读改写会话属性、又不能忍受并发覆盖的流程。
     */
    GATE

}
