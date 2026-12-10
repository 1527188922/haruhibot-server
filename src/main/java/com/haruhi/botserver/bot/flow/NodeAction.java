package com.haruhi.botserver.bot.flow;

/**
 * 节点动作：既是"匹配规则"，也是"匹配成功后要做的事"。
 * <p>
 * 两者不拆开是有意的——匹配过程中往往已经拿到了执行需要的参数（比如"这条消息里有没有图"），
 * 拆成两个方法只会让参数再算一遍。
 *
 * @param <D> 节点自定义数据类型
 */
@FunctionalInterface
public interface NodeAction<D> {

    /**
     * @param ctx 运行时上下文，可读节点数据与会话属性、可直接回消息
     * @return 走向信号，不要返回 null
     */
    NodeResult run(NodeContext<D> ctx) throws Exception;
}
