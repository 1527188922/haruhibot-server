package com.haruhi.botserver.features.wecom.support;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;

/**
 * 测试向量与加密工具
 * <p>
 * 加密能力只存在于测试代码中，生产侧只需要解密。
 */
public final class WeComTestVectors {

    public static final String TOKEN = "QDG6eK";
    public static final String AES_KEY = "jWmYm7qr5nMoAUwZRjGtBxmz3KA1tkAj3ykkR6q2B2C";
    public static final String CORP_ID = "wx5823bf96d3bd56c7";

    /** 微信官方示例 echostr，解密后为 1616140317555161061 */
    public static final String OFFICIAL_ECHOSTR =
            "P9nAzCzyDtyTWESHep1vC5X9xho/qYX3Zpb4yKa9SKld1DsH3Iyt3tP3zNdtp+4RPcs8TgAE7OaBO+FZXvnaqQ==";
    public static final String OFFICIAL_PLAIN = "1616140317555161061";
    public static final String OFFICIAL_SIGNATURE = "5c45ff5e21c57e6ad56bac8758b79b1d9ac89fd3";
    public static final String OFFICIAL_TIMESTAMP = "1409659589";
    public static final String OFFICIAL_NONCE = "263014780";

    private WeComTestVectors() {
    }

    /**
     * 按企业微信协议加密
     */
    public static String encrypt(String encodingAesKey, String receiveId, String plain) throws Exception {
        byte[] key = Base64.getDecoder().decode(encodingAesKey + "=");
        byte[] msg = plain.getBytes(StandardCharsets.UTF_8);
        byte[] receive = receiveId.getBytes(StandardCharsets.UTF_8);
        byte[] random = new byte[16];
        Arrays.fill(random, (byte) 0x41);

        byte[] raw = new byte[16 + 4 + msg.length + receive.length];
        System.arraycopy(random, 0, raw, 0, 16);
        raw[16] = (byte) ((msg.length >> 24) & 0xFF);
        raw[17] = (byte) ((msg.length >> 16) & 0xFF);
        raw[18] = (byte) ((msg.length >> 8) & 0xFF);
        raw[19] = (byte) (msg.length & 0xFF);
        System.arraycopy(msg, 0, raw, 20, msg.length);
        System.arraycopy(receive, 0, raw, 20 + msg.length, receive.length);

        // PKCS#7 补齐，块长 32
        int pad = 32 - (raw.length % 32);
        if (pad == 0) {
            pad = 32;
        }
        byte[] padded = Arrays.copyOf(raw, raw.length + pad);
        for (int i = raw.length; i < padded.length; i++) {
            padded[i] = (byte) pad;
        }

        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key, 0, 16));
        return Base64.getEncoder().encodeToString(cipher.doFinal(padded));
    }

    /**
     * 字典序排序后拼接取 SHA1
     */
    public static String sha1(String... parts) throws Exception {
        String[] array = Arrays.copyOf(parts, parts.length);
        Arrays.sort(array);
        StringBuilder sb = new StringBuilder();
        for (String part : array) {
            sb.append(part);
        }
        byte[] digest = MessageDigest.getInstance("SHA-1").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16));
            hex.append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }
}
