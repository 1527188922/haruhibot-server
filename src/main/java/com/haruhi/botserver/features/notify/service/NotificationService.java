package com.haruhi.botserver.features.notify.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.notify.model.NotifyReport;
import com.haruhi.botserver.features.wecom.service.WeComPushService;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 消息推送
 * <p>
 * 与具体业务无关：给一个标题和正文，按配置的渠道发出去。bot 连接事件只是当前的一个使用者，
 * 以后任何需要推送到手机的消息都走这里。
 * <p>
 * 渠道由 {@code notify.channels} 决定，可多选，逐个发、互不影响：
 * <ul>
 *     <li><b>wecom</b>：走企业微信自建应用，能落到普通微信（微信插件），errcode=0 才是真发出</li>
 *     <li><b>webhook</b>：直连群机器人或 Bark，绕开第三方与自建应用，用于兜底</li>
 * </ul>
 * 只要有一个渠道成功就算送达成功，避免单个渠道故障导致完全收不到消息。
 * <p>
 * webhook 地址和 access_token 一样是凭证，日志里一律不打印地址本身。
 * <p>
 * 发送是同步的：调用方已在虚拟线程（事件分发、消息处理）上执行，再套一层线程池不会更快，
 * 只会多一次线程切换和一份需要管理的资源。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final int HTTP_TIMEOUT_MILLIS = 5000;
    private static final String CHANNEL_WECOM = "wecom";
    private static final String CHANNEL_WEBHOOK = "webhook";

    private final WeComPushService weComPushService;

    public NotifyReport send(String title, String content) {
        List<NotifyReport.ChannelResult> results = new ArrayList<>();
        if (!Configs.getBool(ConfigKey.NOTIFY_ENABLED)) {
            results.add(new NotifyReport.ChannelResult("all", false, "推送未开启（notify.enabled=false）"));
            return NotifyReport.fail(results);
        }

        List<String> channels = Configs.getStrList(ConfigKey.NOTIFY_CHANNELS);
        if (channels == null || channels.isEmpty()) {
            results.add(new NotifyReport.ChannelResult("all", false, "未配置推送渠道（notify.channels）"));
            return NotifyReport.fail(results);
        }

        for (String raw : channels) {
            String channel = StringUtils.trimToEmpty(raw).toLowerCase();
            if (channel.isEmpty()) {
                continue;
            }
            try {
                results.add(switch (channel) {
                    case CHANNEL_WECOM -> sendByWeCom(content);
                    case CHANNEL_WEBHOOK -> sendByWebhook(title, content);
                    default -> new NotifyReport.ChannelResult(channel, false, "未知渠道");
                });
            } catch (Exception e) {
                log.error("推送渠道发送异常 channel:{}", channel, e);
                results.add(new NotifyReport.ChannelResult(channel, false, e.getClass().getSimpleName()));
            }
        }

        boolean success = results.stream().anyMatch(NotifyReport.ChannelResult::success);
        NotifyReport report = success ? NotifyReport.ok(results) : NotifyReport.fail(results);
        if (success) {
            DbLog.info(BusinessModuleEnum.NOTIFY, "消息已推送 title:{} 结果:{}", title, report.summary());
        } else {
            DbLog.warn(BusinessModuleEnum.NOTIFY, "消息推送失败 title:{} 结果:{}", title, report.summary());
        }
        return report;
    }

    // ==================================================================
    // 企业微信自建应用
    // ==================================================================

    private NotifyReport.ChannelResult sendByWeCom(String content) {
        WeComPushService.SendResult result = weComPushService.send(content);
        if (result.success()) {
            return new NotifyReport.ChannelResult(CHANNEL_WECOM, true, "");
        }
        return new NotifyReport.ChannelResult(CHANNEL_WECOM, false,
                "errcode=" + result.errcode() + " " + StringUtils.defaultString(result.errmsg()));
    }

    // ==================================================================
    // webhook
    // ==================================================================

    private NotifyReport.ChannelResult sendByWebhook(String title, String content) {
        String url = StringUtils.trimToEmpty(Configs.getStr(ConfigKey.NOTIFY_WEBHOOK_URL));
        if (url.isEmpty()) {
            return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, false, "未配置 notify.webhook.url");
        }
        String type = StringUtils.trimToEmpty(Configs.getStr(ConfigKey.NOTIFY_WEBHOOK_TYPE, "wecom")).toLowerCase();
        if ("bark".equals(type)) {
            return sendBark(url, title, content);
        }

        JSONObject body = switch (type) {
            // 钉钉群机器人（不加密时 msgtype/text 结构与企微一致）
            case "dingtalk" -> textBody(title, content);
            case "feishu" -> {
                JSONObject json = new JSONObject();
                json.put("msg_type", "text");
                json.put("content", new JSONObject().fluentPut("text", joinText(title, content)));
                yield json;
            }
            // 通用：直接把标题和正文原样 POST 出去，便于自己接一层转发
            case "generic" -> {
                JSONObject json = new JSONObject();
                json.put("title", title);
                json.put("content", content);
                yield json;
            }
            // 默认按企业微信群机器人格式
            default -> textBody(title, content);
        };
        return postJson(url, body.toJSONString());
    }

    /**
     * 企业微信 / 钉钉的群机器人文本消息体结构一致
     */
    private JSONObject textBody(String title, String content) {
        JSONObject json = new JSONObject();
        json.put("msgtype", "text");
        json.put("text", new JSONObject().fluentPut("content", joinText(title, content)));
        return json;
    }

    private NotifyReport.ChannelResult postJson(String url, String body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(HTTP_TIMEOUT_MILLIS))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HttpClientUtil.sendString(request);
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, false, "HTTP " + status);
            }
            String text = response.body();
            String error = extractError(text);
            if (error != null) {
                return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, false, error);
            }
            return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, true, "");
        } catch (Exception e) {
            // 不打印 url：webhook 地址里带 key
            return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, false, e.getClass().getSimpleName());
        }
    }

    /**
     * Bark：地址形如 https://api.day.app/设备key，标题和正文放在路径里
     */
    private NotifyReport.ChannelResult sendBark(String url, String title, String content) {
        String base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        String fullUrl = base + "/" + encode(title) + "/" + encode(content) + "?group=bot";
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(fullUrl))
                    .timeout(Duration.ofMillis(HTTP_TIMEOUT_MILLIS))
                    .GET()
                    .build();
            HttpResponse<String> response = HttpClientUtil.sendString(request);
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, false, "HTTP " + status);
            }
            String text = response.body();
            if (StringUtils.isNotBlank(text)) {
                try {
                    JSONObject json = JSON.parseObject(text);
                    int code = json.getIntValue("code");
                    if (code != 0 && code != 200) {
                        return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, false,
                                StringUtils.defaultString(json.getString("message"), "code=" + code));
                    }
                } catch (Exception ignored) {
                    // 非 JSON 响应按成功处理，Bark 自定义服务端可能返回纯文本
                }
            }
            return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, true, "");
        } catch (Exception e) {
            return new NotifyReport.ChannelResult(CHANNEL_WEBHOOK, false, e.getClass().getSimpleName());
        }
    }

    /**
     * 从响应体里提取错误信息，返回 null 表示成功
     * <p>
     * 兼容几种常见返回：企微/钉钉的 errcode、飞书新版 code、飞书旧版 StatusCode
     */
    private String extractError(String text) {
        if (StringUtils.isBlank(text)) {
            return null;
        }
        try {
            JSONObject json = JSON.parseObject(text);
            if (json.containsKey("errcode")) {
                int errcode = json.getIntValue("errcode");
                return errcode == 0 ? null : "errcode=" + errcode + " " + json.getString("errmsg");
            }
            if (json.containsKey("code")) {
                int code = json.getIntValue("code");
                return code == 0 ? null : "code=" + code + " " + json.getString("msg");
            }
            if (json.containsKey("StatusCode")) {
                int code = json.getIntValue("StatusCode");
                return code == 0 ? null : "StatusCode=" + code + " " + json.getString("StatusMessage");
            }
            return null;
        } catch (Exception e) {
            // 不是 JSON：只要 HTTP 200 就认为对方收到了
            return null;
        }
    }

    private String joinText(String title, String content) {
        return StringUtils.isBlank(title) ? content : "【" + title + "】\n" + content;
    }

    private String encode(String value) {
        return URLEncoder.encode(StringUtils.defaultString(value), StandardCharsets.UTF_8).replace("+", "%20");
    }
}
