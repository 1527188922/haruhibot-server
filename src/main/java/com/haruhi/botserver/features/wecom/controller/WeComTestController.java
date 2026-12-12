package com.haruhi.botserver.features.wecom.controller;

import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.wecom.service.WeComPushService;
import com.haruhi.botserver.shared.annotation.IgnoreAuthentication;
import com.haruhi.botserver.shared.model.HttpResp;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 企业微信联调接口
 * <p>
 * 仅用于配置阶段验证 CorpId/AgentId/Secret/可信IP 是否配通，不参与掉线通知业务。
 * 调用口令复用回调 Token，未配置回调 Token 时该接口不可用，避免被外部当成任意发信通道。
 */
@Slf4j
@RestController
@RequestMapping(SysConstants.CONTEXT_PATH + "/wecom")
@RequiredArgsConstructor
public class WeComTestController {

    private final WeComPushService weComPushService;

    /**
     * 发送一条测试消息
     *
     * @param content  消息内容，不传则用默认测试文案
     * @param markdown 是否强制以 markdown 发送；false 时按配置 wecom.push.msgtype（默认 text）。
     *                 注意：微信插件不支持 markdown，普通微信里只会看到「暂不支持此消息类型」
     * @param key      调用口令，必须等于 wecom.callback.token
     */
    @IgnoreAuthentication
    @PostMapping("/push/test")
    public HttpResp<Map<String, Object>> pushTest(
            @RequestParam(value = "content", required = false) String content,
            @RequestParam(value = "markdown", required = false, defaultValue = "false") boolean markdown,
            @RequestParam(value = "key", required = false) String key) {

        String expect = Configs.getStr(ConfigKey.WECOM_CALLBACK_TOKEN);
        if (StringUtils.isBlank(expect)) {
            return HttpResp.fail("请先配置 wecom.callback.token，该值同时作为本接口的调用口令", null);
        }
        if (!expect.equals(key)) {
            return HttpResp.fail("调用口令不正确", null);
        }

        String text = StringUtils.isNotBlank(content)
                ? content
                : "企业微信推送联调成功\n时间：" + java.time.LocalDateTime.now();
        WeComPushService.SendResult result = markdown
                ? weComPushService.send("markdown", "markdown", text)
                : weComPushService.send(text);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("msgtype", markdown ? "markdown" : weComPushService.resolveMsgType());
        data.put("errcode", result.errcode());
        data.put("errmsg", result.errmsg());
        data.put("to", Configs.getStr(ConfigKey.WECOM_PUSH_TO, "@all"));
        if (result.success()) {
            return HttpResp.success("已发送，请查看企业微信/微信插件", data);
        }
        return HttpResp.fail(result.errmsg(), data);
    }
}
