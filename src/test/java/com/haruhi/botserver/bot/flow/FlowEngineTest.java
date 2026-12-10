package com.haruhi.botserver.bot.flow;

import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.integration.onebot.model.Message;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 流程引擎的走向语义：下钻、结束、跳转、透明消费、回根重试。
 * <p>
 * 这些用例就是旧机制做不到、也是识图 v2 依赖的部分。
 */
class FlowEngineTest {

    private final FlowEngine engine = new FlowEngine();
    private final Bot bot = mock(Bot.class);

    private static Message message(final String raw) {
        Message message = new Message();
        message.setSelfId(1L);
        message.setGroupId(2L);
        message.setUserId(3L);
        message.setRawMessage(raw);
        return message;
    }

    /**
     * 只有文本等于 data 才算匹配，命中后计数 +1
     */
    private static NodeAction<String> eq(final AtomicInteger counter, final NodeResult result) {
        return ctx -> {
            if (!ctx.data().equals(ctx.message().getRawMessage())) {
                return NodeResult.notMatched();
            }
            counter.incrementAndGet();
            return result;
        };
    }

    @Test
    @DisplayName("next 下钻 + end 结束：结束之后即使还有子节点也不再执行")
    void nextThenEnd() {
        AtomicInteger aCount = new AtomicInteger();
        AtomicInteger b1Count = new AtomicInteger();
        AtomicInteger b2Count = new AtomicInteger();

        Flow<String> flow = Flow.<String>builder("t-next-end")
                .root(FlowNode.<String>node("a").data("a")
                        .action(eq(aCount, NodeResult.next()))
                        .child(FlowNode.<String>node("b1").data("b1").action(eq(b1Count, NodeResult.next())))
                        .child(FlowNode.<String>node("b2").data("b2").action(eq(b2Count, NodeResult.end()))))
                .build();

        FlowOutcome first = engine.handle(flow, bot, message("a"));
        assertTrue(first.matched());
        assertTrue(first.consumed());
        assertEquals("a", first.cursorId());

        // b2 自己声明结束：它的子节点（这里没有）以及同层剩余节点都不再参与
        FlowOutcome second = engine.handle(flow, bot, message("b2"));
        assertTrue(second.matched());
        assertNull(second.cursorId());

        assertEquals(1, aCount.get());
        assertEquals(0, b1Count.get());
        assertEquals(1, b2Count.get());

        // 会话已结束，同样的消息重新从根节点开始匹配，根节点不认 "b2"
        assertFalse(engine.handle(flow, bot, message("b2")).matched());
    }

    @Test
    @DisplayName("叶子节点返回 next 时自动收尾，等价于旧机制的终结点")
    void leafNextMeansEnd() {
        AtomicInteger aCount = new AtomicInteger();
        Flow<String> flow = Flow.<String>builder("t-leaf")
                .root(FlowNode.<String>node("a").data("a").action(eq(aCount, NodeResult.next())))
                .build();

        FlowOutcome outcome = engine.handle(flow, bot, message("a"));
        assertTrue(outcome.matched());
        assertNull(outcome.cursorId(), "没有子节点还留着游标没有意义");

        // 会话没留下，下一条消息仍然从根节点开始，于是同一句话可以再触发一次
        assertNull(engine.handle(flow, bot, message("a")).cursorId());
        assertEquals(2, aCount.get());
    }

    @Test
    @DisplayName("FALLBACK_ROOT：本层不中时回根节点重试，重试仍不中则保持原游标")
    void fallbackRoot() {
        AtomicInteger aCount = new AtomicInteger();
        AtomicInteger bCount = new AtomicInteger();

        Flow<String> flow = Flow.<String>builder("t-fallback")
                .options(FlowOptions.defaults().unmatched(UnmatchedPolicy.FALLBACK_ROOT))
                .root(FlowNode.<String>node("a").data("a")
                        .action(eq(aCount, NodeResult.next()))
                        .child(FlowNode.<String>node("b").data("b").action(eq(bCount, NodeResult.end()))))
                .build();

        engine.handle(flow, bot, message("a"));

        // 等待态里又发了一次入口命令：子节点不认，回根节点重新触发
        FlowOutcome again = engine.handle(flow, bot, message("a"));
        assertTrue(again.matched());
        assertEquals("a", again.cursorId());
        assertEquals(2, aCount.get());

        // 完全不相干的消息：回根也不中，游标保持不动，交给后面的 handler
        FlowOutcome other = engine.handle(flow, bot, message("随便说点什么"));
        assertFalse(other.matched());
        assertFalse(other.consumed());

        // 游标还在 a，补图仍然能命中子节点
        assertTrue(engine.handle(flow, bot, message("b")).matched());
        assertEquals(1, bCount.get());
    }

    @Test
    @DisplayName("transparent：命中并推进会话，但依然把消息交给后面的 handler")
    void transparentDoesNotConsume() {
        Flow<String> flow = Flow.<String>builder("t-transparent")
                .root(FlowNode.<String>node("a").data("a")
                        .action(ctx -> NodeResult.next().transparent())
                        .child(FlowNode.<String>node("b").data("b")
                                .action(ctx -> NodeResult.notMatched())))
                .build();

        FlowOutcome outcome = engine.handle(flow, bot, message("a"));
        assertTrue(outcome.matched());
        assertFalse(outcome.consumed());
        assertEquals("a", outcome.cursorId());
    }

    @Test
    @DisplayName("jump：跳到另一棵树上的节点，不要求父子关系")
    void jumpAcrossBranches() {
        AtomicInteger aCount = new AtomicInteger();
        AtomicInteger c1Count = new AtomicInteger();
        AtomicInteger c2Count = new AtomicInteger();

        Flow<String> flow = Flow.<String>builder("t-jump")
                .root(FlowNode.<String>node("a").data("a")
                        .action(eq(aCount, NodeResult.jump("c2"))))
                .root(FlowNode.<String>node("c").data("c")
                        .action(eq(c1Count, NodeResult.next()))
                        .child(FlowNode.<String>node("c1").data("c1").action(eq(c1Count, NodeResult.next())))
                        .child(FlowNode.<String>node("c2").data("c2").action(eq(c2Count, NodeResult.end()))))
                .build();

        // a 命中后跳到 c2：游标落在 c2 的父节点 c 上，下一条消息在 c 的子节点里找
        FlowOutcome jumped = engine.handle(flow, bot, message("a"));
        assertEquals("c", jumped.cursorId());

        FlowOutcome hit = engine.handle(flow, bot, message("c2"));
        assertTrue(hit.matched());
        assertEquals("c2", hit.nodeId());
        assertEquals(1, c2Count.get());
        assertEquals(1, aCount.get());
    }

    @Test
    @DisplayName("未匹配策略 KEEP_SESSION：不中时不推进也不清会话")
    void keepSessionByDefault() {
        Flow<String> flow = Flow.<String>builder("t-keep")
                .options(FlowOptions.defaults())
                .root(FlowNode.<String>node("a").data("a")
                        .action(ctx -> "a".equals(ctx.message().getRawMessage())
                                ? NodeResult.next() : NodeResult.notMatched())
                        .child(FlowNode.<String>node("b").data("b")
                                .action(ctx -> "b".equals(ctx.message().getRawMessage())
                                        ? NodeResult.end() : NodeResult.notMatched())))
                .build();

        engine.handle(flow, bot, message("a"));
        assertFalse(engine.handle(flow, bot, message("x")).matched());
        assertEquals("b", engine.handle(flow, bot, message("b")).nodeId());
    }
}
