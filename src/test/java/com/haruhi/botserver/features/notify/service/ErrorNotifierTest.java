package com.haruhi.botserver.features.notify.service;

import com.haruhi.botserver.bot.session.BotContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.WebSocketSession;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 未捕获 Error 推送测试
 * <p>
 * 验证三个会影响线上表现的行为：
 * 没有可用连接时必须落到常规渠道（否则 OOM 消息等于没发）；
 * 并发 OOM 反复触发只能发一条（否则手机会被刷屏）；
 * 发送本身失败不能再向外抛（handler 里再抛只会多一行无用的 JVM 日志）。
 */
class ErrorNotifierTest {

    private final NotificationService notificationService = mock(NotificationService.class);
    private final ErrorNotifier notifier = new ErrorNotifier(notificationService);

    @AfterEach
    void clean() {
        BotContainer.removeAllClient();
    }

    @Test
    void 没有可用连接时走常规渠道() {
        notifier.onError(new Thread(), new OutOfMemoryError("Java heap space"));

        verify(notificationService, times(1)).send(eq("Bot 服务异常"), contains("Java heap space"));
    }

    @Test
    void 会话已关闭的bot不会被选中() {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("session-closed");
        when(session.isOpen()).thenReturn(false);
        BotContainer.add(10001L, session);

        notifier.onError(new Thread(), new OutOfMemoryError("Java heap space"));

        verify(notificationService, times(1)).send(anyString(), anyString());
    }

    @Test
    void 同一窗口内重复的错误只发一次() {
        notifier.onError(Thread.currentThread(), new StackOverflowError());
        notifier.onError(Thread.currentThread(), new OutOfMemoryError("Java heap space"));

        verify(notificationService, times(1)).send(anyString(), anyString());
    }

    @Test
    void 文案带上错误类型与线程信息() {
        notifier.onError(Thread.currentThread(), new OutOfMemoryError("Java heap space"));

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(notificationService).send(eq("Bot 服务异常"), content.capture());
        String text = content.getValue();
        assertTrue(text.contains("java.lang.OutOfMemoryError"), text);
        assertTrue(text.contains("详情：Java heap space"), text);
        assertTrue(text.contains("线程：平台线程"), text);
        assertTrue(text.contains("服务器："), text);
    }

    @Test
    void 发送失败不向外抛异常() {
        doThrow(new RuntimeException("network down")).when(notificationService).send(anyString(), anyString());

        assertDoesNotThrow(() -> notifier.onError(new Thread(), new OutOfMemoryError()),
                "handler 里再抛异常只会多一行误导排查的日志");
    }
}
