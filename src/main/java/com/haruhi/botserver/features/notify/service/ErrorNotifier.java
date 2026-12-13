package com.haruhi.botserver.features.notify.service;

import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.bot.session.BotContainer;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.notify.support.NotifyText;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.MessageTypeEnum;
import com.haruhi.botserver.integration.onebot.model.SendMsgResp;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 未捕获 Error 的消息推送
 * <p>
 * 业务代码普遍 catch Exception，OOM、StackOverflowError 这类 Error 会一路冒到线程的
 * {@link Thread.UncaughtExceptionHandler}。堆 OOM 之后进程通常没死 —— 只是出错的线程结束，
 * 其他线程和 GC 还有机会跑，所以这里还能把「出了什么错」发出去。
 * <p>
 * 注册时机取 {@link ApplicationReadyEvent}：启动期容器没就绪，配置和推送渠道都取不到，
 * 提前注册只会在启动失败时产生一堆无意义的发送尝试。
 * <p>
 * 发送顺序（由快到慢）：
 * <ol>
 *     <li>bot 会话还在、QQ 在线 → 私聊第一个超级管理员，走 ws 直连</li>
 *     <li>没有可用会话 / 没有超管 / ws 没发出去 → {@link NotificationService} 的常规渠道（企业微信、webhook）</li>
 * </ol>
 * 优先 ws 是因为它不依赖公网 HTTP 和第三方 token，OOM 时少一层内存开销，也是平时看消息的地方。
 * <p>
 * 两个必须的兜底：
 * <ul>
 *     <li>预留一块内存：OOM 时堆已经满了，而发消息本身要序列化 JSON、建 socket 缓冲区，
 *     所以触发时先把预留的内存释放掉，给发送腾出空间</li>
 *     <li>时间窗去重：并发 OOM 会让 handler 被反复触发（实测 8 个线程同时 OOM 触发 8 次），
 *     同一窗口内只发第一件</li>
 * </ul>
 * 做不到的：GC overhead limit exceeded（线程抢不到 CPU）、堆外内存耗尽、
 * 被 OS OOM killer 杀掉（SIGKILL，没有任何回调），这些只能靠站外探活。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ErrorNotifier {

    private static final int RESERVE_BYTES = 8 * 1024 * 1024;
    private static final long DEDUP_WINDOW_MILLIS = 5 * 60 * 1000L;
    private static final long WS_SEND_TIMEOUT_MILLIS = 5000L;
    private static final String TITLE = "Bot 服务异常";

    private final NotificationService notificationService;

    /**
     * 发送异常消息用的备用内存，触发时置空交给 GC。
     * 不写 readonly 不是笔误：需要能在运行时丢弃引用。
     */
    private volatile byte[] reserve = new byte[RESERVE_BYTES];

    private final AtomicLong lastNotifyTime = new AtomicLong(0);

    @EventListener(ApplicationReadyEvent.class)
    public void install() {
        Thread.setDefaultUncaughtExceptionHandler(this::onError);
        log.info("已注册未捕获异常推送处理器，预留内存 {}MB", RESERVE_BYTES / 1024 / 1024);
    }

    /**
     * 兜底处理未捕获的 Error
     * <p>
     * 这里的任何异常都不能再往外抛：handler 里抛出只会多打印一行 JVM 日志，
     * 覆盖不掉原本要发的消息，却会误导排查方向。
     */
    void onError(Thread thread, Throwable error) {
        try {
            log.error("未捕获异常，线程：{}{}", thread.isVirtual() ? "虚拟线程" : "平台线程",
                    thread.getName().isEmpty() ? "" : "(" + thread.getName() + ")", error);
        } catch (Throwable ignored) {
            // 日志格式化也会分配内存，OOM 时允许失败
        }

        try {
            if (!acquireNotifySlot()) {
                return;
            }
            releaseReserve();

            String content = buildContent(thread, error);
            if (sendByWs(content)) {
                return;
            }
            notificationService.send(TITLE, content);
        } catch (Throwable ignored) {
            // 走到这里说明连发送都失败了（多半是内存彻底耗尽），没有更好的兜底手段
        }
    }

    /**
     * 抢占一次发送机会，窗口内的重复 Error 直接丢掉
     */
    private boolean acquireNotifySlot() {
        long now = System.currentTimeMillis();
        while (true) {
            long last = lastNotifyTime.get();
            if (now - last < DEDUP_WINDOW_MILLIS) {
                return false;
            }
            if (lastNotifyTime.compareAndSet(last, now)) {
                return true;
            }
        }
    }

    private void releaseReserve() {
        byte[] buffer = reserve;
        reserve = null;
        if (buffer != null) {
            log.info("已释放预留内存 {}MB，用于发送异常通知", buffer.length / 1024 / 1024);
        }
    }

    /**
     * 私聊第一个超级管理员
     *
     * @return true 表示已通过 ws 发出，不再走其它渠道
     */
    private boolean sendByWs(String content) {
        Bot bot = pickAvailableBot();
        if (bot == null) {
            log.info("没有可用的 bot 会话，异常通知转常规渠道");
            return false;
        }
        List<Long> superUsers = Configs.getList(ConfigKey.BOT_SUPERUSERS, Long.class, Collections.emptyList());
        if (superUsers.isEmpty()) {
            log.info("未配置超级管理员，异常通知转常规渠道");
            return false;
        }
        Long userId = superUsers.get(0);
        SyncResponse<SendMsgResp> response = bot.sendSyncMessage(userId, null, MessageTypeEnum.privat.getType(),
                MessageHolder.instanceText("【" + TITLE + "】\n" + content), WS_SEND_TIMEOUT_MILLIS);
        if (response != null && response.isSuccess()) {
            log.info("异常通知已通过 ws 发送给超级管理员 {}", userId);
            return true;
        }
        log.warn("异常通知 ws 发送失败，转常规渠道 原因：{}",
                response == null ? "无响应" : StringUtils.defaultIfBlank(response.getWording(), response.getStatus()));
        return false;
    }

    /**
     * 找一条能发消息的连接：会话还在，且 QQ 没有下线
     * <p>
     * 容器里可能同时挂着多条连接（重连时的旧会话），所以遍历而不是取第一个。
     */
    private Bot pickAvailableBot() {
        for (Bot bot : BotContainer.getBots()) {
            if (bot != null && bot.isOnline() && bot.isSessionOpen()) {
                return bot;
            }
        }
        return null;
    }

    private String buildContent(Thread thread, Throwable error) {
        String threadName = StringUtils.defaultString(thread.getName());
        return "错误：" + error.getClass().getName()
                + "\n详情：" + StringUtils.defaultIfBlank(error.getMessage(), "无")
                + "\n线程：" + (thread.isVirtual() ? "虚拟线程" : "平台线程")
                + (threadName.isEmpty() ? "" : "（" + threadName + "）")
                + "\n时间：" + NotifyText.now()
                + "\n服务器：" + NotifyText.serverName();
    }
}
