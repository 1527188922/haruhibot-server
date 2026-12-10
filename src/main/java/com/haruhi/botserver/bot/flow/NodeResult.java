package com.haruhi.botserver.bot.flow;

import org.apache.commons.lang3.StringUtils;

/**
 * 节点执行结果：往哪走 + 是否阻断后续 handler。
 * <p>
 * 这两个维度是刻意拆开的。旧机制里 {@code run()} 只返回一个 boolean，它同时被当成
 * "匹配成功"和"吃掉这条消息"，于是"匹配了但还想让后面的 handler 也看一眼"这种需求无法表达。
 * 现在：
 * <ul>
 *     <li>{@code move} 决定会话游标怎么动，由引擎消费；</li>
 *     <li>{@code consume} 决定 {@code handle()} 返回什么，由调用方（handler）消费。</li>
 * </ul>
 * 默认 {@code consume = true}（匹配即阻断，与旧行为一致），需要放行时链式 {@link #transparent()}。
 * <p>
 * 工厂方法都是 {@link NodeMove} 的语法糖，没有额外的引擎分支：
 * <pre>
 * notMatched()  → NONE
 * next()        → SELF      进入刚执行节点的子层
 * stay()        → KEEP      游标不动
 * back()        → PARENT    回上一层
 * end()         → CLEAR     结束会话，剩余子节点不再执行
 * jump(id)      → TO_PARENT_OF  下一条消息执行指定节点（可跨分支）
 * enter(id)     → TO_NODE       下一条消息进入指定节点的子层
 * </pre>
 */
public record NodeResult(NodeMove move, String targetId, boolean consume) {

    public NodeResult {
        if (move == null) {
            throw new IllegalArgumentException("move is null");
        }
        if ((move == NodeMove.TO_NODE || move == NodeMove.TO_PARENT_OF) && StringUtils.isBlank(targetId)) {
            throw new IllegalArgumentException("跳转必须指定目标节点 id: " + move);
        }
    }

    /**
     * 该节点不认这条消息，引擎继续看同级的下一个节点，并且不碰会话
     */
    public static NodeResult notMatched() {
        return new NodeResult(NodeMove.NONE, null, false);
    }

    /**
     * 匹配成功，游标落到本节点：下一条消息在它的子节点里找
     */
    public static NodeResult next() {
        return new NodeResult(NodeMove.SELF, null, true);
    }

    /**
     * 匹配成功，游标保持不动：下一条消息还会在同一层（含本节点）继续匹配
     */
    public static NodeResult stay() {
        return new NodeResult(NodeMove.KEEP, null, true);
    }

    /**
     * 匹配成功，游标回到上一层
     */
    public static NodeResult back() {
        return new NodeResult(NodeMove.PARENT, null, true);
    }

    /**
     * 匹配成功，会话立即结束：就算还有子节点没执行，也不再往下走
     */
    public static NodeResult end() {
        return new NodeResult(NodeMove.CLEAR, null, true);
    }

    /**
     * 匹配成功，下一条消息执行指定节点（不要求与当前节点存在父子关系）
     * <p>
     * 落到的是"目标节点的父节点"这一层，因此目标节点的兄弟节点同样可能被匹配——
     * 这正是菜单式交互想要的：跳到"确认"层之后，用户仍然可以说"取消"。
     */
    public static NodeResult jump(final String nodeId) {
        return new NodeResult(NodeMove.TO_PARENT_OF, nodeId, true);
    }

    /**
     * 匹配成功，下一条消息进入指定节点的子层（目标节点本身不会被执行）
     */
    public static NodeResult enter(final String nodeId) {
        return new NodeResult(NodeMove.TO_NODE, nodeId, true);
    }

    /**
     * 本条消息继续向后面的 handler 传递（{@code handle()} 返回 false）
     */
    public NodeResult transparent() {
        return new NodeResult(move, targetId, false);
    }

    /**
     * 显式指定是否阻断后续 handler
     */
    public NodeResult consume(final boolean consume) {
        return new NodeResult(move, targetId, consume);
    }

    /**
     * 是否有节点匹配（{@link NodeMove#NONE} 视为未匹配）
     */
    public boolean matched() {
        return move != NodeMove.NONE;
    }
}
