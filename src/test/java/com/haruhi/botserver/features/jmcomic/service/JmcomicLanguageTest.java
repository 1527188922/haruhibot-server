package com.haruhi.botserver.features.jmcomic.service;

import com.haruhi.botserver.features.jmcomic.model.JmApiLanguage;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * JM接口请求必须带语言参数，且默认是简体中文。
 *
 * <p>对齐 Android 工程 {@code core/protocol/ApiScheme.kt}：官方App给每个GET请求自动补
 * {@code lang}，服务端据此返回简中 / 繁中的文案。不传语言时本工程统一走简体中文，
 * 否则服务端默认回的是繁体（{@code 漢化}）。
 */
class JmcomicLanguageTest {

    @Test
    void languageDefaultsToSimplifiedChinese() {
        Map<String, Object> params = JmcomicService.withLanguage(new HashMap<>(), null);
        assertEquals("CN", params.get("lang"));
        assertEquals("CN", JmcomicService.withLanguage(new HashMap<>(), JmApiLanguage.CN).get("lang"));
    }

    @Test
    void explicitTraditionalChineseWins() {
        Map<String, Object> params = JmcomicService.withLanguage(new HashMap<>(), JmApiLanguage.TW);
        assertEquals("TW", params.get("lang"));
    }
}
