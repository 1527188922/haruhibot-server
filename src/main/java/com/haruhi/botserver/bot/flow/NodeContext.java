package com.haruhi.botserver.bot.flow;

import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;

import java.util.List;

/**
 * 节点运行时上下文。
 * <p>
 * 只暴露节点真正需要的东西：消息、会话属性、回消息的快捷方法。
 * 引擎、缓存、并发这些细节不出现在这里，节点作者不用关心。
 *
 * @param <D> 节点自定义数据类型
 */
public final class NodeContext<D> {

    private final Bot bot;
    private final Message message;
    private final FlowNode<D> node;
    private final FlowSession session;
    private final Runnable sessionInvalidator;

    NodeContext(final Bot bot, final Message message, final FlowNode<D> node, final FlowSession session,
                final Runnable sessionInvalidator) {
        this.bot = bot;
        this.message = message;
        this.node = node;
        this.session = session;
        this.sessionInvalidator = sessionInvalidator;
    }

    public Bot bot() {
        return bot;
    }

    public Message message() {
        return message;
    }

    public String nodeId() {
        return node.id();
    }

    /**
     * 节点定义时携带的数据（所有会话共享，只读）
     */
    public D data() {
        return node.data();
    }

    public FlowSession session() {
        return session;
    }

    public <V> V attr(final String name) {
        return session.attr(name);
    }

    public <V> V attr(final String name, final java.util.function.Supplier<V> defaultValue) {
        return session.attr(name, defaultValue);
    }

    public void attr(final String name, final Object value) {
        session.attr(name, value);
    }

    public void removeAttr(final String name) {
        session.removeAttr(name);
    }

    public void reply(final String text) {
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                MessageHolder.instanceText(text));
    }

    public void reply(final List<MessageHolder> holders) {
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), holders);
    }

    /**
     * 立刻作废当前会话。
     * <p>
     * 用于"动作还要跑很久，但流程状态不该继续拦消息"的场景（比如搜图要几十秒）：
     * 先清会话再干活，期间的图片就不会再命中等待态。调用后请返回 {@link NodeResult#end()}，
     * 否则引擎会按返回值重新写入会话。
     */
    public void clearSession() {
        sessionInvalidator.run();
    }
}
