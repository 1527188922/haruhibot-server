package com.haruhi.botserver.bot.flow;

/**
 * 节点动作抛异常时怎么办。
 * <p>
 * 默认的"当成没匹配"只适合纯匹配型节点。如果动作已经发过消息（副作用已发生），
 * 再返回未匹配会让后面的 handler 继续处理同一条消息，用户就会收到两条回复，
 * 这时应该选 {@link #CONSUMED}。
 */
public enum FailPolicy {

    /**
     * 记日志，把该节点当成没匹配，继续看同级的下一个节点，最终可能返回未匹配
     */
    SWALLOW_AS_NOT_MATCHED,

    /**
     * 记日志，停止遍历，按"已消费但游标不动"返回：
     * 副作用已经发生了，就别再让后面的 handler 重复处理同一条消息
     */
    CONSUMED,

    /**
     * 记日志后把异常抛给分发器，由它按 handler 级别的异常策略处理（开发期排查用）
     */
    PROPAGATE

}
