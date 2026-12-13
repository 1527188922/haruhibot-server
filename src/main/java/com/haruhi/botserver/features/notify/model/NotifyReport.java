package com.haruhi.botserver.features.notify.model;

import java.util.List;

/**
 * 一次推送的发送结果
 * <p>
 * 多渠道是「尽力而为」：只要有一个渠道成功，就认为接收方能看到这条消息，
 * 但每个渠道的明细都会保留，配置阶段排查「为什么没收到」时直接看明细即可。
 *
 * @param success  是否至少有一个渠道发送成功
 * @param channels 各渠道明细
 */
public record NotifyReport(boolean success, List<ChannelResult> channels) {

    /**
     * 单个渠道的结果
     *
     * @param channel 渠道标识 wecom/webhook
     * @param success 是否成功
     * @param detail  成功为空，失败为可读原因（不含密钥）
     */
    public record ChannelResult(String channel, boolean success, String detail) {
    }

    public static NotifyReport ok(List<ChannelResult> channels) {
        return new NotifyReport(true, channels);
    }

    public static NotifyReport fail(List<ChannelResult> channels) {
        return new NotifyReport(false, channels);
    }

    /**
     * 给日志和联调接口用的一行摘要，例如：wecom=成功；webhook=失败(未配置地址)
     */
    public String summary() {
        if (channels == null || channels.isEmpty()) {
            return "没有可用的推送渠道";
        }
        StringBuilder sb = new StringBuilder();
        for (ChannelResult result : channels) {
            if (!sb.isEmpty()) {
                sb.append("；");
            }
            sb.append(result.channel()).append('=');
            if (result.success()) {
                sb.append("成功");
            } else {
                sb.append("失败(").append(result.detail()).append(')');
            }
        }
        return sb.toString();
    }
}
