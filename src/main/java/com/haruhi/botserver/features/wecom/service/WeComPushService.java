package com.haruhi.botserver.features.wecom.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 企业微信应用消息推送
 * <p>
 * 两个接口：先换 access_token（有效期7200秒，这里缓存6900秒），再调 message/send。
 * token 失效（42001/40014）时清缓存并重试一次，避免时钟漂移或提前过期导致的偶发失败。
 * <p>
 * 前置条件：应用已配置「企业可信IP」，且调用方出口 IP 在白名单内，否则返回 60020。
 */
@Slf4j
@Service
public class WeComPushService {

    private static final String TOKEN_URL = "https://qyapi.weixin.qq.com/cgi-bin/gettoken";
    private static final String SEND_URL = "https://qyapi.weixin.qq.com/cgi-bin/message/send";

    /** token 有效期 7200 秒，提前 5 分钟过期，避免边界失效 */
    private static final Duration TOKEN_TTL = Duration.ofSeconds(6900);
    /** 单次 HTTP 超时，单位毫秒 */
    private static final int HTTP_TIMEOUT_MILLIS = 5000;

    /** token 失效相关错误码：42001 token过期、40014 token非法 */
    private static final int ERR_TOKEN_EXPIRED = 42001;
    private static final int ERR_TOKEN_INVALID = 40014;

    private final Cache<String, String> tokenCache = Caffeine.newBuilder()
            .expireAfterWrite(TOKEN_TTL)
            .maximumSize(8)
            .build();

    /**
     * 按配置 wecom.push.msgtype 发送消息，失败只记日志不抛异常，避免影响调用方（掉线检测链路）
     * <p>
     * 默认 text：微信插件（原企业号，即普通微信里的「我的企业」）<b>不支持 markdown</b>，
     * 发 markdown 只会提示「暂不支持此消息类型，请在企业微信中查看」，纯文本才是两端都能看的唯一格式。
     *
     * @param content 消息内容，text 类型下请传纯文本，换行用 \n
     * @return 发送结果
     */
    public SendResult send(String content) {
        String msgType = resolveMsgType();
        return send(msgType, msgType, content);
    }

    /**
     * 推送纯文本消息，两端（企业微信 + 微信插件）都能正常显示
     */
    public boolean sendText(String content) {
        return send("text", "text", content).success();
    }

    /**
     * 推送 markdown 消息，仅企业微信客户端可见，普通微信会提示不支持
     */
    public boolean sendMarkdown(String content) {
        return send("markdown", "markdown", content).success();
    }

    /**
     * 当前生效的消息类型，非 markdown 一律按 text 处理
     */
    public String resolveMsgType() {
        String configured = Configs.getStr(ConfigKey.WECOM_PUSH_MSGTYPE, "text");
        return "markdown".equalsIgnoreCase(StringUtils.trimToEmpty(configured)) ? "markdown" : "text";
    }

    /**
     * 发送消息
     *
     * @param msgType   消息类型 text/markdown
     * @param bodyField 消息体字段名，与 msgType 同名
     * @param content   消息内容
     */
    public SendResult send(String msgType, String bodyField, String content) {
        if (!Configs.getBool(ConfigKey.WECOM_PUSH_ENABLED)) {
            return SendResult.fail(-1, "未开启企业微信推送（wecom.push.enabled=false）");
        }
        String corpId = Configs.getStr(ConfigKey.WECOM_CORP_ID);
        String agentId = Configs.getStr(ConfigKey.WECOM_AGENT_ID);
        String secret = Configs.getStr(ConfigKey.WECOM_SECRET);
        if (StringUtils.isBlank(corpId) || StringUtils.isBlank(agentId) || StringUtils.isBlank(secret)) {
            return SendResult.fail(-1, "企业微信配置不完整，需要 wecom.corp-id、wecom.agent-id、wecom.secret");
        }

        String to = Configs.getStr(ConfigKey.WECOM_PUSH_TO, "@all");
        JSONObject body = new JSONObject();
        body.put("touser", to);
        body.put("msgtype", msgType);
        body.put("agentid", parseAgentId(agentId));
        body.put(bodyField, new JSONObject().fluentPut("content", content));

        SendResult result = doSend(corpId, secret, body);
        if (result.errcode() == ERR_TOKEN_EXPIRED || result.errcode() == ERR_TOKEN_INVALID) {
            log.info("企业微信 access_token 已失效（errcode:{}），清缓存后重试一次", result.errcode());
            tokenCache.invalidate(corpId);
            result = doSend(corpId, secret, body);
        }

        if (result.success()) {
            DbLog.info(BusinessModuleEnum.WECOM, "企业微信消息推送成功，接收人：{}", to);
        } else {
            DbLog.warn(BusinessModuleEnum.WECOM, "企业微信消息推送失败，errcode:{} errmsg:{}",
                    result.errcode(), result.errmsg());
        }
        return result;
    }

    private SendResult doSend(String corpId, String secret, JSONObject body) {
        String token = getAccessToken(corpId, secret);
        if (token == null) {
            return SendResult.fail(-1, "获取 access_token 失败，请检查 CorpId/Secret 与可信IP配置");
        }
        try {
            String url = SEND_URL + "?access_token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(HTTP_TIMEOUT_MILLIS))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toJSONString(), StandardCharsets.UTF_8))
                    .build();
            String resp = HttpClientUtil.sendString(request).body();
            if (StringUtils.isBlank(resp)) {
                return SendResult.fail(-1, "企业微信接口无响应");
            }
            JSONObject json = JSON.parseObject(resp);
            int errcode = json.getIntValue("errcode");
            String errmsg = json.getString("errmsg");
            return errcode == 0 ? SendResult.ok() : SendResult.fail(errcode, errmsg);
        } catch (Exception e) {
            // 异常信息里可能带 URL，token 是拼接在 query 上的，这里只打异常类型和消息
            log.error("调用企业微信发送接口异常", e);
            return SendResult.fail(-1, e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    /**
     * 取 access_token，缓存命中直接返回
     */
    private String getAccessToken(String corpId, String secret) {
        return tokenCache.get(corpId, key -> fetchAccessToken(corpId, secret));
    }

    private String fetchAccessToken(String corpId, String secret) {
        try {
            String url = TOKEN_URL
                    + "?corpid=" + URLEncoder.encode(corpId, StandardCharsets.UTF_8)
                    + "&corpsecret=" + URLEncoder.encode(secret, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(HTTP_TIMEOUT_MILLIS))
                    .GET()
                    .build();
            String resp = HttpClientUtil.sendString(request).body();
            if (StringUtils.isBlank(resp)) {
                log.error("获取企业微信 access_token 失败：接口无响应");
                return null;
            }
            JSONObject json = JSON.parseObject(resp);
            int errcode = json.getIntValue("errcode");
            if (errcode != 0) {
                // 60020 通常就是可信IP未配置或出口IP变了
                DbLog.warn(BusinessModuleEnum.WECOM, "获取 access_token 失败，errcode:{} errmsg:{}",
                        errcode, json.getString("errmsg"));
                return null;
            }
            return json.getString("access_token");
        } catch (Exception e) {
            log.error("获取企业微信 access_token 异常", e);
            return null;
        }
    }

    private int parseAgentId(String agentId) {
        try {
            return Integer.parseInt(agentId.trim());
        } catch (NumberFormatException e) {
            log.warn("wecom.agent-id 不是数字：{}，发送会失败", agentId);
            return -1;
        }
    }

    /**
     * 推送结果
     *
     * @param success 是否成功
     * @param errcode 企业微信错误码，成功为0；本地失败为-1
     * @param errmsg  错误说明
     */
    public record SendResult(boolean success, int errcode, String errmsg) {

        public static SendResult ok() {
            return new SendResult(true, 0, "ok");
        }

        public static SendResult fail(int errcode, String errmsg) {
            return new SendResult(false, errcode, errmsg);
        }
    }
}
