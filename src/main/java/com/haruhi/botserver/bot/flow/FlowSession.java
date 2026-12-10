package com.haruhi.botserver.bot.flow;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 一次流程会话：游标 + 业务状态。
 * <p>
 * 游标 {@link #nodeId} 是"下一条消息在这棵子树里找候选"的那个节点，为 null 表示会话不存在。
 * 会话放在引擎的 {@code CacheMap} 里，写入即续期：命中节点会 put 一次，
 * 没命中的消息（用户在聊别的）不会续命，重活过期继续走原来的逻辑。
 * <p>
 * {@link #attributes} 是给人存的业务状态（已选的番剧、已确认的参数等）。
 * 节点定义里的 data 是所有会话共享的只读数据，不要往里写运行态。
 */
public final class FlowSession {

    private final String key;
    private volatile String nodeId;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private volatile long createdAt;
    private volatile long updatedAt;

    public FlowSession(final String key) {
        this.key = key;
        long now = System.currentTimeMillis();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String key() {
        return key;
    }

    public String nodeId() {
        return nodeId;
    }

    void nodeId(final String nodeId) {
        this.nodeId = nodeId;
    }

    public Map<String, Object> attributes() {
        return attributes;
    }

    @SuppressWarnings("unchecked")
    public <V> V attr(final String name) {
        return (V) attributes.get(name);
    }

    @SuppressWarnings("unchecked")
    public <V> V attr(final String name, final java.util.function.Supplier<V> defaultValue) {
        Object value = attributes.get(name);
        if (value == null) {
            return defaultValue == null ? null : defaultValue.get();
        }
        return (V) value;
    }

    public void attr(final String name, final Object value) {
        if (value == null) {
            attributes.remove(name);
        } else {
            attributes.put(name, value);
        }
    }

    public void removeAttr(final String name) {
        attributes.remove(name);
    }

    void touch() {
        this.updatedAt = System.currentTimeMillis();
    }

    public long createdAt() {
        return createdAt;
    }

    public long updatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "FlowSession{key=" + key + ", node=" + nodeId + ", attrs=" + attributes.size() + "}";
    }
}
