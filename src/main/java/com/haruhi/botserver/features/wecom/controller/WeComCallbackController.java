package com.haruhi.botserver.features.wecom.controller;

import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.wecom.support.WeComCrypt;
import com.haruhi.botserver.shared.annotation.IgnoreAuthentication;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 企业微信接收消息回调地址
 * <p>
 * 用途：企业未认证时，配置「企业可信IP」的前置条件之一就是在应用里填写「接收消息服务器URL」，
 * 而填写时企业微信会立刻向该地址发一次 GET 请求做归属验证，必须验签、解密 echostr 并原样返回明文。
 * 本端点通过验证后，才可以去后台配置企业可信IP，进而调用发消息接口。
 * <p>
 * 访问地址：http://{公网IP}:{端口}/api/wecom/callback
 * 该地址同时接受 GET（URL验证）与 POST（消息推送），POST 仅落日志，不做业务处理。
 */
@Slf4j
@RestController
@RequestMapping(SysConstants.CONTEXT_PATH + "/wecom")
public class WeComCallbackController {

    /**
     * 企业微信推送的 XML 里 Encrypt 节点，用正则取 CDATA，避免引入 XML 解析器带来的 XXE 风险
     */
    private static final Pattern ENCRYPT_NODE = Pattern.compile(
            "<Encrypt>\\s*<!\\[CDATA\\[(.*?)]]>\\s*</Encrypt>", Pattern.DOTALL);

    /**
     * 配置回调URL时企业微信发起的归属验证
     * <p>
     * 返回 HTTP 200 + 解密后的明文即视为通过；失败返回 403，企业微信侧会提示配置不通过。
     * 注意响应体只能是明文本身，不能包 JSON、不能带引号。
     */
    @IgnoreAuthentication
    @GetMapping(value = "/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> verifyUrl(
            @RequestParam(value = "msg_signature", required = false) String msgSignature,
            @RequestParam(value = "signature", required = false) String signature,
            @RequestParam(value = "timestamp", required = false) String timestamp,
            @RequestParam(value = "nonce", required = false) String nonce,
            @RequestParam(value = "echostr", required = false) String echostr) {

        if (!Configs.getBool(ConfigKey.WECOM_CALLBACK_ENABLED)) {
            log.warn("收到企业微信回调URL验证请求，但 wecom.callback.enabled=false，已拒绝");
            return text(HttpStatus.NOT_FOUND, "");
        }

        String signatureValue = StringUtils.isNotBlank(msgSignature) ? msgSignature : signature;
        if (StringUtils.isBlank(echostr)) {
            // 未带 echostr 说明不是归属验证，而是企业微信的连通性探测或人工访问
            log.info("企业微信回调地址被访问，未带 echostr 参数，IP参数忽略");
            return text(HttpStatus.OK, "ok");
        }

        WeComCrypt crypt = buildCrypt();
        if (crypt == null) {
            return text(HttpStatus.INTERNAL_SERVER_ERROR, "");
        }

        String plain = crypt.verifyUrl(signatureValue, timestamp, nonce, echostr);
        if (plain == null) {
            DbLog.warn(BusinessModuleEnum.WECOM,
                    "回调URL验证未通过，请检查 wecom.callback.token / wecom.callback.aes-key 是否与企业微信后台一致");
            return text(HttpStatus.FORBIDDEN, "");
        }

        DbLog.info(BusinessModuleEnum.WECOM, "回调URL验证通过，可前往企业微信后台配置企业可信IP");
        return text(HttpStatus.OK, plain);
    }

    /**
     * 企业微信推送的事件/消息
     * <p>
     * 当前只做验签、解密与日志记录，不处理具体业务；响应空体即符合企业微信要求。
     * 如果后续不需要接收消息，把应用里的「接收消息」保持开启也不会影响发消息。
     */
    @IgnoreAuthentication
    @PostMapping(value = "/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> receive(
            @RequestParam(value = "msg_signature", required = false) String msgSignature,
            @RequestParam(value = "signature", required = false) String signature,
            @RequestParam(value = "timestamp", required = false) String timestamp,
            @RequestParam(value = "nonce", required = false) String nonce,
            @RequestBody(required = false) String body) {

        if (!Configs.getBool(ConfigKey.WECOM_CALLBACK_ENABLED)) {
            return text(HttpStatus.OK, "");
        }

        WeComCrypt crypt = buildCrypt();
        if (crypt == null || StringUtils.isBlank(body)) {
            return text(HttpStatus.OK, "");
        }

        Matcher matcher = ENCRYPT_NODE.matcher(body);
        if (!matcher.find()) {
            DbLog.warn(BusinessModuleEnum.WECOM, "企业微信推送内容中没有找到Encrypt节点，已忽略");
            return text(HttpStatus.OK, "");
        }

        String encrypt = matcher.group(1);
        String signatureValue = StringUtils.isNotBlank(msgSignature) ? msgSignature : signature;
        if (!crypt.checkSignature(signatureValue, timestamp, nonce, encrypt)) {
            DbLog.warn(BusinessModuleEnum.WECOM, "企业微信推送消息签名不匹配，已忽略");
            return text(HttpStatus.OK, "");
        }

        try {
            String plain = crypt.decrypt(encrypt);
            log.info("收到企业微信推送消息：{}", plain);
        } catch (GeneralSecurityException e) {
            DbLog.warn(BusinessModuleEnum.WECOM, "企业微信推送消息解密失败：" + e.getMessage());
        }
        return text(HttpStatus.OK, "");
    }

    /**
     * 按当前配置构造加解密器，配置不全时返回 null 并记录缺失项
     */
    private WeComCrypt buildCrypt() {
        String token = Configs.getStr(ConfigKey.WECOM_CALLBACK_TOKEN);
        String aesKey = Configs.getStr(ConfigKey.WECOM_CALLBACK_AES_KEY);
        String corpId = Configs.getStr(ConfigKey.WECOM_CORP_ID);
        if (StringUtils.isBlank(token) || StringUtils.isBlank(aesKey)) {
            DbLog.warn(BusinessModuleEnum.WECOM,
                    "回调配置不完整，请先填写 wecom.callback.token 与 wecom.callback.aes-key");
            return null;
        }
        try {
            return new WeComCrypt(token, aesKey, corpId);
        } catch (IllegalArgumentException e) {
            DbLog.warn(BusinessModuleEnum.WECOM, "回调配置有误：" + e.getMessage());
            return null;
        }
    }

    private ResponseEntity<String> text(HttpStatus status, String body) {
        return ResponseEntity.status(status)
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body(body);
    }
}
