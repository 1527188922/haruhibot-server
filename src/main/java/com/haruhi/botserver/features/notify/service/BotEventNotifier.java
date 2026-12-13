package com.haruhi.botserver.features.notify.service;

import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * bot 连接事件的消息推送
 * <p>
 * 只负责把事件拼成给人看的文案，发送交给 {@link NotificationService}。事件发生即推一条，
 * 不做状态机、不做延迟确认、不做心跳检测：
 * <ul>
 *     <li>{@link #wsConnected} NapCat 的 websocket 连上来</li>
 *     <li>{@link #botOnline} 收到生命周期 connect/enable，QQ 登录成功</li>
 *     <li>{@link #wsClosed} websocket 断开/异常，主动停止接入也走这里</li>
 *     <li>{@link #botOffline} 收到生命周期 disable，QQ 已下线</li>
 * </ul>
 * 连接抖动（客户端自动重连）期间消息会偏多，这是简单换来的代价。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotEventNotifier {

    private static final String TITLE_CONNECTED = "Bot 连接接入";
    private static final String TITLE_ONLINE = "Bot 上线";
    private static final String TITLE_OFFLINE = "Bot 掉线";
    private static final String TITLE_QQ_OFFLINE = "Bot 离线";

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final NotificationService notificationService;

    /**
     * NapCat 的 websocket 连上来了，此时还没收到 QQ 登录成功的事件
     */
    public void wsConnected(String sessionId) {
        push(TITLE_CONNECTED, "状态：WebSocket 已连接",
                "会话：" + shortSession(sessionId));
    }

    /**
     * QQ 登录成功（生命周期 connect/enable）
     */
    public void botOnline(Long botId) {
        push(TITLE_ONLINE, "QQ：" + botId, "状态：登录成功");
    }

    /**
     * websocket 断开或异常
     *
     * @param botId     机器人qq号，为 null 表示这条连接还没上报过生命周期事件
     * @param sessionId 会话id，botId 为空时用它定位
     * @param reason    断开原因
     */
    public void wsClosed(Long botId, String sessionId, String reason) {
        push(TITLE_OFFLINE,
                botId == null ? "QQ：未知（连接未上报登录事件）" : "QQ：" + botId,
                "原因：" + reason,
                "会话：" + shortSession(sessionId));
    }

    /**
     * QQ 已下线（生命周期 disable），连接可能还在，但已经发不出消息
     */
    public void botOffline(Long botId) {
        push(TITLE_QQ_OFFLINE, "QQ：" + botId, "原因：QQ 已下线（被踢或账号异常）");
    }

    private void push(String title, String... lines) {
        String content = String.join("\n", lines) + "\n时间：" + LocalDateTime.now().format(TIME_FORMAT)
                + "\n服务器：" + hostName();
        DbLog.info(BusinessModuleEnum.NOTIFY, "推送消息 title:{}", title);
        notificationService.send(title, content);
    }

    private String shortSession(String sessionId) {
        String value = StringUtils.defaultString(sessionId);
        return value.length() > 8 ? value.substring(0, 8) : value;
    }

    private String hostName() {
        String configured = StringUtils.trimToEmpty(Configs.getStr(ConfigKey.INTERNET_HOST, ""));
        if (!configured.isEmpty()) {
            return configured;
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "未知";
        }
    }
}
