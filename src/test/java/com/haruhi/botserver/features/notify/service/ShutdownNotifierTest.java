package com.haruhi.botserver.features.notify.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 进程退出通知测试
 * <p>
 * 重点验证两件会影响线上观感的事：
 * 一是启动没走完就关闭时不该发（否则启动失败也会收到「服务已停止」）；
 * 二是重复触发只能发一次（容器关闭事件在部分场景会重复到达）。
 */
class ShutdownNotifierTest {

    private final NotificationService notificationService = mock(NotificationService.class);
    private final ShutdownNotifier notifier = new ShutdownNotifier(notificationService);

    @Test
    void 启动未完成时关闭不发消息() {
        notifier.onContextClosed();
        verifyNoInteractions(notificationService);
        assertFalse(notifier.isShuttingDown(), "启动失败场景不需要进入关闭态");
    }

    @Test
    void 正常关闭时发一条并进入关闭态() {
        notifier.onReady();
        notifier.onContextClosed();

        verify(notificationService, times(1)).send(eq("Bot 服务已停止"), contains("服务进程正常退出"));
        assertTrue(notifier.isShuttingDown());
    }

    @Test
    void 重复的关闭事件只发一次() {
        notifier.onReady();
        notifier.onContextClosed();
        notifier.onContextClosed();

        verify(notificationService, times(1)).send(anyString(), anyString());
    }

    @Test
    void 发送失败不抛异常() {
        notifier.onReady();
        doThrow(new RuntimeException("network down")).when(notificationService).send(anyString(), anyString());

        assertDoesNotThrow(notifier::onContextClosed, "退出阶段失败不能影响关闭流程");
    }
}
