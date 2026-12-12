package com.haruhi.botserver.features.wecom.support;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * 企业微信回调加解密测试
 */
class WeComCryptTest {

    private static final String TOKEN = WeComTestVectors.TOKEN;
    private static final String AES_KEY = WeComTestVectors.AES_KEY;
    private static final String CORP_ID = WeComTestVectors.CORP_ID;

    @Test
    void 签名与解密往返一致() throws Exception {
        String plain = "<xml><Content><![CDATA[服务器掉线了]]></Content></xml>";
        String encrypt = WeComTestVectors.encrypt(AES_KEY, CORP_ID, plain);

        String signature = WeComTestVectors.sha1(TOKEN, "1409659589", "263014780", encrypt);
        WeComCrypt crypt = new WeComCrypt(TOKEN, AES_KEY, CORP_ID);

        Assertions.assertTrue(crypt.checkSignature(signature, "1409659589", "263014780", encrypt),
                "签名校验应通过");
        Assertions.assertEquals(plain, crypt.decrypt(encrypt), "解密结果应与原文一致");
    }

    @Test
    void 签名错误时校验失败() throws Exception {
        WeComCrypt crypt = new WeComCrypt(TOKEN, AES_KEY, CORP_ID);
        String encrypt = WeComTestVectors.encrypt(AES_KEY, CORP_ID, "hello");
        Assertions.assertFalse(crypt.checkSignature("deadbeef", "1409659589", "263014780", encrypt),
                "签名不匹配时不应通过");
    }

    @Test
    void receiveId不匹配时解密失败() throws Exception {
        String encrypt = WeComTestVectors.encrypt(AES_KEY, "wx_other_corp", "hello");
        WeComCrypt crypt = new WeComCrypt(TOKEN, AES_KEY, CORP_ID);
        Exception e = Assertions.assertThrows(Exception.class, () -> crypt.decrypt(encrypt));
        Assertions.assertTrue(e.getMessage().contains("receiveId"), "应提示CorpId不匹配，实际：" + e.getMessage());
    }

    @Test
    void aesKey长度非法时构造失败() {
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new WeComCrypt(TOKEN, "tooShort", CORP_ID));
    }

    @Test
    void token为空时构造失败() {
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new WeComCrypt("", AES_KEY, CORP_ID));
    }

    /**
     * 微信官方文档公开的测试向量，用于证明实现与微信/企业微信协议互通
     * <p>
     * 来源：微信公众平台《加解密方案说明》示例数据，企业微信复用同一套协议。
     */
    @Test
    void 官方测试向量解密一致() throws Exception {
        WeComCrypt crypt = new WeComCrypt(TOKEN, AES_KEY, CORP_ID);

        Assertions.assertTrue(crypt.checkSignature(WeComTestVectors.OFFICIAL_SIGNATURE,
                        WeComTestVectors.OFFICIAL_TIMESTAMP, WeComTestVectors.OFFICIAL_NONCE,
                        WeComTestVectors.OFFICIAL_ECHOSTR),
                "官方示例的签名应校验通过");
        Assertions.assertEquals(WeComTestVectors.OFFICIAL_PLAIN, crypt.decrypt(WeComTestVectors.OFFICIAL_ECHOSTR),
                "官方示例的 echostr 解密结果应与文档一致");
    }

    /**
     * 回调URL验证入口：签名对但 echostr 解不出时应返回 null，而不是抛异常
     */
    @Test
    void 验证入口在密文非法时返回null() {
        WeComCrypt crypt = new WeComCrypt(TOKEN, AES_KEY, CORP_ID);
        String bad = "not-a-valid-cipher";
        String signature = Assertions.assertDoesNotThrow(
                () -> WeComTestVectors.sha1(TOKEN, "1", "2", bad));
        Assertions.assertNull(crypt.verifyUrl(signature, "1", "2", bad));
    }
}
