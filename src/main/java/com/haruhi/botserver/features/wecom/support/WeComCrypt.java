package com.haruhi.botserver.features.wecom.support;

import lombok.extern.slf4j.Slf4j;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;

/**
 * 企业微信接收消息回调的验签与解密
 * <p>
 * 与企业微信官方 WXBizMsgCrypt 等价，但不引第三方依赖，只用 JDK 的 AES。
 * <p>
 * 协议要点：
 * <ul>
 *     <li>EncodingAESKey 是 43 位 Base64 字符串，补一个 "=" 后解出 32 字节作为 AES-256 的 key</li>
 *     <li>算法 AES/CBC/NoPadding，IV 取 key 的前 16 字节，密文本身是 PKCS#7 补齐的</li>
 *     <li>明文结构：16字节随机串 + 4字节大端消息长度 + 消息体 + receiveId（自建应用为企业CorpId）</li>
 *     <li>签名是对 token、timestamp、nonce、密文 四个值字典序排序后拼接取 SHA1</li>
 * </ul>
 * 详细协议见 https://developer.work.weixin.qq.com/document/path/90968
 */
@Slf4j
public class WeComCrypt {

    /** 随机串长度 */
    private static final int RANDOM_LEN = 16;
    /** 消息长度字段占用的字节数 */
    private static final int MSG_LEN_BYTES = 4;
    /** AES-256 的 key 长度 */
    private static final int AES_KEY_BYTES = 32;

    private final String token;
    private final byte[] aesKey;
    /**
     * 企业 CorpId，用于校验解密结果里的 receiveId；为空时跳过校验
     */
    private final String receiveId;

    public WeComCrypt(String token, String encodingAesKey, String receiveId) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("回调 Token 不能为空");
        }
        if (encodingAesKey == null || encodingAesKey.isBlank()) {
            throw new IllegalArgumentException("回调 EncodingAESKey 不能为空");
        }
        if (encodingAesKey.length() != 43) {
            throw new IllegalArgumentException("回调 EncodingAESKey 长度必须为43位，当前为" + encodingAesKey.length() + "位");
        }
        byte[] key = Base64.getDecoder().decode(encodingAesKey + "=");
        if (key.length != AES_KEY_BYTES) {
            throw new IllegalArgumentException("回调 EncodingAESKey 解码后长度必须是32字节，当前为" + key.length);
        }
        this.token = token;
        this.aesKey = key;
        this.receiveId = receiveId;
    }

    /**
     * 校验回调签名
     *
     * @param signature 企业微信传来的 msg_signature（部分场景字段名为 signature）
     * @param timestamp 时间戳
     * @param nonce     随机串
     * @param encrypt   密文，URL验证时为 echostr，消息推送时为 Encrypt 字段
     */
    public boolean checkSignature(String signature, String timestamp, String nonce, String encrypt) {
        if (signature == null || timestamp == null || nonce == null || encrypt == null) {
            return false;
        }
        String expect = sha1(token, timestamp, nonce, encrypt);
        return MessageDigest.isEqual(expect.getBytes(StandardCharsets.UTF_8),
                signature.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 解密回调密文
     *
     * @param encrypt Base64 编码的密文
     * @return 明文内容
     * @throws GeneralSecurityException 解密失败或 receiveId 不匹配
     */
    public String decrypt(String encrypt) throws GeneralSecurityException {
        byte[] cipherText;
        try {
            cipherText = Base64.getDecoder().decode(encrypt);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("密文不是合法的Base64", e);
        }

        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        SecretKeySpec keySpec = new SecretKeySpec(aesKey, "AES");
        IvParameterSpec iv = new IvParameterSpec(aesKey, 0, 16);
        cipher.init(Cipher.DECRYPT_MODE, keySpec, iv);
        byte[] plain = cipher.doFinal(cipherText);

        int pad = plain[plain.length - 1] & 0xFF;
        if (pad < 1 || pad > 32 || pad > plain.length) {
            throw new GeneralSecurityException("解密结果补位非法，EncodingAESKey 可能不匹配");
        }
        int contentLen = plain.length - pad;
        if (contentLen < RANDOM_LEN + MSG_LEN_BYTES) {
            throw new GeneralSecurityException("解密结果长度不足");
        }

        int msgLen = readInt(plain, RANDOM_LEN);
        if (msgLen < 0 || RANDOM_LEN + MSG_LEN_BYTES + msgLen > contentLen) {
            throw new GeneralSecurityException("解密结果中的消息长度非法：" + msgLen);
        }

        String message = new String(plain, RANDOM_LEN + MSG_LEN_BYTES, msgLen, StandardCharsets.UTF_8);
        String fromReceiveId = new String(plain, RANDOM_LEN + MSG_LEN_BYTES + msgLen,
                contentLen - RANDOM_LEN - MSG_LEN_BYTES - msgLen, StandardCharsets.UTF_8);

        if (receiveId != null && !receiveId.isBlank() && !receiveId.equals(fromReceiveId)) {
            throw new GeneralSecurityException("receiveId 不匹配，配置的CorpId是[" + receiveId
                    + "]，解密得到的是[" + fromReceiveId + "]");
        }
        return message;
    }

    /**
     * 企业微信配置回调URL时发起的 GET 验证：验签后解密 echostr，把明文原样返回
     *
     * @return 验证通过返回明文；失败返回 null（调用方直接响应空体）
     */
    public String verifyUrl(String msgSignature, String timestamp, String nonce, String echostr) {
        if (!checkSignature(msgSignature, timestamp, nonce, echostr)) {
            log.warn("企业微信回调URL验证失败：签名不匹配，请核对回调 Token 是否与后台一致");
            return null;
        }
        try {
            return decrypt(echostr);
        } catch (GeneralSecurityException e) {
            log.warn("企业微信回调URL验证失败：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 大端序读取4字节整数
     */
    private static int readInt(byte[] src, int offset) {
        return ((src[offset] & 0xFF) << 24)
                | ((src[offset + 1] & 0xFF) << 16)
                | ((src[offset + 2] & 0xFF) << 8)
                | (src[offset + 3] & 0xFF);
    }

    /**
     * 字典序排序后拼接取 SHA1，转小写十六进制
     */
    private String sha1(String... parts) {
        String[] array = Arrays.copyOf(parts, parts.length);
        Arrays.sort(array);
        StringBuilder sb = new StringBuilder();
        for (String part : array) {
            sb.append(part);
        }        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] bytes = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("计算SHA1失败", e);
        }
    }
}
