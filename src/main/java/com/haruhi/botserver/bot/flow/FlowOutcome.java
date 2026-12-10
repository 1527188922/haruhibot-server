package com.haruhi.botserver.bot.flow;

/**
 * 一次 {@code handle()} 的结果。
 * <p>
 * {@code matched} 和 {@code consumed} 是两件事：
 * 节点匹配了不代表要吃掉这条消息——匹配后 {@link NodeResult#transparent()} 依然可以让
 * 后面的 handler 继续处理。
 *
 * @param matched  是否有节点匹配（会话是否被推进）
 * @param consumed 是否阻断后续 handler，也就是 {@code onMessage} 应该返回的值
 * @param nodeId   命中的节点 id，没命中为 null
 * @param cursorId 执行完之后游标落在哪个节点，会话已结束为 null
 */
public record FlowOutcome(boolean matched, boolean consumed, String nodeId, String cursorId) {

    static FlowOutcome notMatched() {
        return new FlowOutcome(false, false, null, null);
    }

    static FlowOutcome busy() {
        return new FlowOutcome(false, false, null, null);
    }

    @Override
    public String toString() {
        return "FlowOutcome{matched=" + matched + ", consumed=" + consumed
                + ", node=" + nodeId + ", cursor=" + cursorId + "}";
    }
}
