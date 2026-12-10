package com.haruhi.botserver.bot.flow;

import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.infrastructure.cache.CacheMap;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.shared.util.LockKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 流程引擎：会话存取 + 节点遍历 + 游标推进。
 * <p>
 * handler 只需要定义树，然后：
 * <pre>
 * return engine.handle(flow, bot, message).consumed();
 * </pre>
 * 一条消息最多命中一个节点（同级按定义顺序，先中先得）。命中后由 {@link NodeResult} 决定游标去哪，
 * 引擎只负责把游标写回去，不掺和任何业务语义。
 * <p>
 * 会话过期时间由 {@link FlowOptions#ttl} 决定，且**只在命中节点时续期**：
 * 用户在流程之外聊别的事情，不会把"等待补参数"的窗口意外延长。
 */
@Slf4j
@Component
public class FlowEngine {

    /**
     * flowId -> 该流程的会话表。按流程隔离，过期时间和容量互不影响
     */
    private final Map<String, CacheMap<String, FlowSession>> stores = new ConcurrentHashMap<>();

    /**
     * 处理一条消息
     *
     * @return 走向结果，{@link FlowOutcome#consumed()} 就是 handler 该返回的值
     */
    public <D> FlowOutcome handle(final Flow<D> flow, final Bot bot, final Message message) {
        final String key = sessionKey(flow, message);
        if (flow.options().concurrency() == ConcurrencyMode.GATE) {
            KeyedGate.Handle gate = KeyedGate.tryEnter(key, "flow:" + flow.id());
            if (gate == null) {
                log.debug("flow[{}] 会话忙，本次跳过 key={}", flow.id(), key);
                return FlowOutcome.busy();
            }
            try (gate) {
                return doHandle(flow, bot, message, key);
            }
        }
        return doHandle(flow, bot, message, key);
    }

    /**
     * 主动结束某个会话（用户发"取消"、后台刷新缓存等场景）
     */
    public <D> void reset(final Flow<D> flow, final Message message) {
        sessions(flow).remove(sessionKey(flow, message));
    }

    /**
     * 清掉某条流程的全部会话
     */
    public <D> void resetAll(final Flow<D> flow) {
        sessions(flow).removeAll();
    }

    private <D> FlowOutcome doHandle(final Flow<D> flow, final Bot bot, final Message message, final String key) {
        final CacheMap<String, FlowSession> sessionStore = sessions(flow);
        final FlowSession stored = sessionStore.get(key);
        final FlowNode<D> cursor = stored == null ? null : flow.node(stored.nodeId());

        // 会话存在且游标有子节点 → 在本层找；没有会话 → 从根节点找
        final List<FlowNode<D>> candidates = cursor == null ? flow.roots() : cursor.children();

        FlowSession working = stored == null ? new FlowSession(key) : stored;
        Runnable invalidator = () -> sessionStore.remove(key);

        Attempt<D> attempt = attempt(flow, bot, message, working, invalidator, candidates);

        // 本层不中时按策略回根节点再试一次。注意是"重试"不是"重置"：
        // 二次尝试也失败时不能动游标，否则用户随口说句话就把流程打回起点
        if (!attempt.matched() && stored != null && cursor != null
                && flow.options().unmatched() == UnmatchedPolicy.FALLBACK_ROOT) {
            attempt = attempt(flow, bot, message, working, invalidator, flow.roots());
        }

        if (!attempt.matched()) {
            if (stored != null && flow.options().unmatched() == UnmatchedPolicy.RESET) {
                sessionStore.remove(key);
                log.debug("flow[{}] 未匹配，按策略重置会话 key={}", flow.id(), key);
            }
            return FlowOutcome.notMatched();
        }

        final NodeResult result = attempt.result();
        final String nextCursor = resolveCursor(flow, working, attempt.node(), result);

        if (nextCursor == null) {
            sessionStore.remove(key);
            log.debug("flow[{}] 会话结束 node={} key={}", flow.id(), attempt.node().display(), key);
        } else {
            working.nodeId(nextCursor);
            working.touch();
            // put 会重置 expireAfterWrite，也就是"命中即续期"；未命中的消息不会走到这里
            sessionStore.put(key, working);
            log.debug("flow[{}] 命中 node={} move={} cursor={} key={}",
                    flow.id(), attempt.node().display(), result.move(), nextCursor, key);
        }

        return new FlowOutcome(true, result.consume(), attempt.node().id(), nextCursor);
    }

    /**
     * 按定义顺序遍历同一层的节点，返回第一个匹配的
     */
    private <D> Attempt<D> attempt(final Flow<D> flow, final Bot bot, final Message message,
                                   final FlowSession session, final Runnable invalidator,
                                   final List<FlowNode<D>> nodes) {
        for (FlowNode<D> node : nodes) {
            NodeContext<D> ctx = new NodeContext<>(bot, message, node, session, invalidator);
            long start = System.nanoTime();
            NodeResult result;
            try {
                result = node.action().run(ctx);
            } catch (Exception e) {
                log.error("flow[{}] 节点 {} 执行异常 key={} cost={}ms",
                        flow.id(), node.display(), session.key(), costMillis(start), e);
                switch (flow.options().failPolicy()) {
                    case PROPAGATE -> {
                        if (e instanceof RuntimeException runtimeException) {
                            throw runtimeException;
                        }
                        throw new IllegalStateException("flow node action failed: " + node.id(), e);
                    }
                    // 副作用已经发生了（可能已经回了消息），就不能再让后面的 handler 重来一遍
                    case CONSUMED -> {
                        return new Attempt<>(true, node, new NodeResult(NodeMove.KEEP, null, true));
                    }
                    default -> {
                        continue;
                    }
                }
            }

            if (result == null) {
                log.warn("flow[{}] 节点 {} 返回 null，按未匹配处理 key={}", flow.id(), node.display(), session.key());
                result = NodeResult.notMatched();
            }

            log.debug("flow[{}] node={} move={} consume={} cost={}ms key={}",
                    flow.id(), node.display(), result.move(), result.consume(), costMillis(start), session.key());

            if (result.matched()) {
                return new Attempt<>(true, node, result);
            }
        }
        return Attempt.notMatched();
    }

    /**
     * 把 {@link NodeMove} 换算成新的游标（null 表示会话结束）
     */
    private <D> String resolveCursor(final Flow<D> flow, final FlowSession session,
                                     final FlowNode<D> matched, final NodeResult result) {
        NodeMove move = result.move();

        // 声明式终止 + 叶子节点自动收尾：没有子节点还往下走没有意义，
        // 和旧机制"没有子节点就是终结点"的语义保持一致
        if (move == NodeMove.SELF && (matched.terminate() || !matched.hasChildren())) {
            move = NodeMove.CLEAR;
        }

        return switch (move) {
            case NONE, KEEP -> session.nodeId();
            case SELF -> matched.id();
            case PARENT -> {
                FlowNode<D> cursor = flow.node(session.nodeId());
                yield cursor == null ? null : cursor.parentId();
            }
            case CLEAR -> null;
            case TO_NODE -> {
                FlowNode<D> target = target(flow, result);
                yield target == null ? null : target.id();
            }
            case TO_PARENT_OF -> {
                FlowNode<D> target = target(flow, result);
                yield target == null ? null : target.parentId();
            }
        };
    }

    private <D> FlowNode<D> target(final Flow<D> flow, final NodeResult result) {
        FlowNode<D> target = flow.node(result.targetId());
        if (target == null) {
            log.error("flow[{}] 跳转目标不存在 id={}，按结束处理", flow.id(), result.targetId());
        }
        return target;
    }

    private CacheMap<String, FlowSession> sessions(final Flow<?> flow) {
        return stores.computeIfAbsent(flow.id(),
                ignored -> new CacheMap<>(flow.options().ttl(), flow.options().ttlUnit(), flow.options().maxSessions()));
    }

    /**
     * 会话 key：{@code flow:<flowId>:<selfId>:<scope>}。
     * <p>
     * 走 {@link LockKeys} 统一拼装：{@code selfId} 必须进 key，多开时同一个群号在两个 bot 上是两份独立会话；
     * 群聊与私聊用 {@code g}/{@code u} 区分，避免同一个号码的群聊与私聊撞上。
     */
    private String sessionKey(final Flow<?> flow, final Message message) {
        Long groupId = message.getGroupId();
        Long userId = message.getUserId();
        String scope = switch (flow.options().scope()) {
            case GROUP -> groupId == null ? "u" + userId : "g" + groupId;
            case USER -> groupId == null ? "u" + userId : "g" + groupId + ":u" + userId;
        };
        return LockKeys.of("flow:" + flow.id(), message.getSelfId(), scope);
    }

    private long costMillis(final long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private record Attempt<D>(boolean matched, FlowNode<D> node, NodeResult result) {

        static <D> Attempt<D> notMatched() {
            return new Attempt<>(false, null, null);
        }
    }
}
