package com.haruhi.botserver.features.notify.support;

import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import org.apache.commons.lang3.StringUtils;

import java.net.InetAddress;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 推送文案的公共片段：时间与服务标识
 * <p>
 * 告警类消息最怕「半夜收到一条，但不知道是哪台机器」，
 * 所以每条推送都带上时间与服务器名，单独抽出来避免各处写法不一致。
 */
public final class NotifyText {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private NotifyText() {
    }

    public static String now() {
        return LocalDateTime.now().format(TIME_FORMAT);
    }

    /**
     * 优先用配置里的对外地址（internet-host），没有则退回主机名
     */
    public static String serverName() {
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
