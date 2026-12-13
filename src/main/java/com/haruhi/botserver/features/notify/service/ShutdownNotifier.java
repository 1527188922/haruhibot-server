package com.haruhi.botserver.features.notify.service;

import com.haruhi.botserver.features.notify.support.NotifyText;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 进程退出前的最后一条消息
 * <p>
 * 时机取 {@link ContextClosedEvent}：它在容器开始销毁单例之前触发，此刻配置、HTTP 客户端、
 * 渠道 bean 都还活着，是「进程已经决定要退出、但代码还能正常跑」的唯一窗口。
 * 覆盖 systemd {@code stop}（SIGTERM）、Ctrl+C、管理台重启这类正常停止；
 * {@code kill -9}、OOM、断电不会有任何回调，这类只能靠站外探活。
 * <p>
 * 停止期间会置位 {@link #isShuttingDown()}，让其它事件通知直接跳过：
 * 容器关闭 WebSocket 时会触发「Bot 掉线」，但那是关闭导致的，不是真掉线，
 * 发出来只会和本类的消息重复且误导。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ShutdownNotifier {

    private static final String TITLE_STOPPED = "Bot 服务已停止";

    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    private final NotificationService notificationService;

    /** 启动完成才允许发停止通知，避免启动失败时收到「服务已停止」 */
    private volatile boolean ready = false;

    /**
     * 是否正在关闭进程
     */
    public boolean isShuttingDown() {
        return shuttingDown.get();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        ready = true;
    }

    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        if (!ready || !shuttingDown.compareAndSet(false, true)) {
            return;
        }
        try {
            String content = "状态：服务进程正常退出（停止或重启）"
                    + "\n时间：" + NotifyText.now()
                    + "\n服务器：" + NotifyText.serverName();
            notificationService.send(TITLE_STOPPED, content);
        } catch (Exception e) {
            // 退出阶段不再向外抛，避免影响关闭流程
            log.error("发送服务停止通知失败", e);
        }
    }
}
