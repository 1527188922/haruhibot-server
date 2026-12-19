package com.haruhi.botserver.bot.dispatch;

import com.alibaba.fastjson.JSON;
import com.haruhi.botserver.bot.handler.DebounceParam;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.handler.IDebounceable;
import com.haruhi.botserver.bot.handler.IMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.chatrecord.handler.ChatRecordHandler;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.shared.util.IdUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MessageDispatcherPolicyTest {
    @TempDir Path directory;

    @AfterEach void reset() { Configs.resetConfigDirForTest(); }

    @Test
    void dispatcherRegistriesAreIsolatedBetweenContexts() {
        IMessageHandler handler = new IMessageHandler() {
            public int weight() { return 1; }
            public String funName() { return "example"; }
        };
        MessageDispatcher first = new MessageDispatcher(Map.of("example", handler), new DebounceSupport());
        MessageDispatcher second = new MessageDispatcher(Map.of("example", handler), new DebounceSupport());
        assertEquals(1, first.getContainer().size());
        assertEquals(1, second.getContainer().size());
        assertNotSame(first.getContainer(), second.getContainer());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void declaredBackgroundHandlerBypassesGroupRestrictions(boolean disabled) throws Exception {
        Files.createDirectories(directory.resolve("config"));
        Files.writeString(directory.resolve("config/bot.properties"), "bot.switch.disable_group=" + disabled + "\nbot.access_groups=999\n");
        Configs.useConfigDirForTest(directory.toString());
        Message message = JSON.parseObject("{\"message_type\":\"group\",\"group_id\":123,\"user_id\":1,\"self_id\":2}", Message.class);
        MessageDispatcher dispatcher = new MessageDispatcher(Map.of(), new DebounceSupport());
        IMessageHandler ordinary = new IMessageHandler() {
            public int weight() { return 1; }
            public String funName() { return "ordinary"; }
        };
        IMessageHandler background = new IMessageHandler() {
            public int weight() { return 2; }
            public String funName() { return "background"; }
            public boolean bypassGroupRestrictions() { return true; }
        };
        assertEquals(true, ReflectionTestUtils.invokeMethod(dispatcher, "toContinue", ordinary, message));
        assertEquals(false, ReflectionTestUtils.invokeMethod(dispatcher, "toContinue", background, message));
        assertEquals(false, ReflectionTestUtils.invokeMethod(dispatcher, "toContinue", new ChatRecordHandler(), message));
    }

    /**
     * support=false 时处理器不执行，且不消耗防抖窗口；support 翻成 true 后防抖照常生效
     */
    @Test
    void supportGateRunsBeforeDebounce() throws Exception {
        Files.createDirectories(directory.resolve("config"));
        Files.writeString(directory.resolve("config/bot.properties"), "bot.switch.disable_group=false\n");
        Configs.useConfigDirForTest(directory.toString());
        Message message = JSON.parseObject(
                "{\"message_type\":\"group\",\"group_id\":123,\"user_id\":1,\"self_id\":2}", Message.class);

        GatedDebounceHandler handler = new GatedDebounceHandler("support-gate:" + IdUtil.uuid());
        MessageDispatcher dispatcher = new MessageDispatcher(Map.of("gated", handler), new DebounceSupport());

        handler.supportValue = false;
        dispatcher.onEvent(null, message);
        assertEquals(0, handler.invoked.get(), "support=false 不应执行 onMessage");
        assertEquals(0, handler.debounceQueried.get(), "support=false 不应查询防抖参数");

        handler.supportValue = true;
        dispatcher.onEvent(null, message);
        assertEquals(1, handler.invoked.get(), "support=false 期间不应占用防抖窗口，翻成 true 后第一条必须放行");

        dispatcher.onEvent(null, message);
        assertEquals(1, handler.invoked.get(), "窗口内重复消息应被防抖丢弃");
        assertEquals(2, handler.debounceQueried.get());
    }

    /**
     * 未覆盖 support 的处理器保持原有行为（默认 true）
     */
    @Test
    void defaultSupportKeepsHandlerBehavior() throws Exception {
        Files.createDirectories(directory.resolve("config"));
        Files.writeString(directory.resolve("config/bot.properties"), "bot.switch.disable_group=false\n");
        Configs.useConfigDirForTest(directory.toString());
        Message message = JSON.parseObject(
                "{\"message_type\":\"group\",\"group_id\":123,\"user_id\":1,\"self_id\":2}", Message.class);

        RecordingHandler handler = new RecordingHandler();
        MessageDispatcher dispatcher = new MessageDispatcher(Map.of("plain", handler), new DebounceSupport());
        dispatcher.onEvent(null, message);

        assertEquals(1, handler.invoked.get());
    }

    static class RecordingHandler implements IAllMessageHandler {
        final AtomicInteger invoked = new AtomicInteger();

        @Override public int weight() { return 1; }
        @Override public String funName() { return "plain"; }
        @Override public boolean onMessage(Bot bot, Message message) {
            invoked.incrementAndGet();
            return true;
        }
    }

    static class GatedDebounceHandler implements IAllMessageHandler, IDebounceable<Message> {
        final String key;
        final long windowMillis = 60_000L;
        final AtomicInteger invoked = new AtomicInteger();
        final AtomicInteger debounceQueried = new AtomicInteger();
        volatile boolean supportValue;

        GatedDebounceHandler(String key) { this.key = key; }

        @Override public int weight() { return 2; }
        @Override public String funName() { return "gated"; }
        @Override public boolean support(Message message) { return supportValue; }
        @Override public DebounceParam debounceParam(Message event) {
            debounceQueried.incrementAndGet();
            return new DebounceParam(key, windowMillis);
        }
        @Override public boolean onMessage(Bot bot, Message message) {
            invoked.incrementAndGet();
            return true;
        }
    }
}
