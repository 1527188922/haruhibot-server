package com.haruhi.botserver.features.notify;

import com.haruhi.botserver.configuration.metadata.ConfigFile;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.metadata.ControlType;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息推送配置接线测试
 * <p>
 * 覆盖两件容易漏、且线上表现为「改了配置没反应」的事：
 * 一是配置项必须声明在 notify.properties 下（否则读不到外置文件的值）；
 * 二是打包进 jar 的模板文件必须包含全部声明项（否则用户看到的是残缺的配置样例）。
 */
class NotifyConfigTest {

    @Test
    void 推送与企业微信配置项都在同一个文件下() {
        List<ConfigKey> keys = ConfigKey.of(ConfigFile.NOTIFY);
        assertEquals(13, keys.size(), "notify.properties 配置项数量异常：" + keys.size());
        keys.forEach(key -> assertEquals(ConfigFile.NOTIFY, key.getFile(), key.getKey()));

        assertNotNull(ConfigKey.of("notify.enabled"));
        assertNotNull(ConfigKey.of("notify.channels"));
        assertNotNull(ConfigKey.of("notify.webhook.url"));
        assertNotNull(ConfigKey.of("wecom.corp-id"));
        assertNotNull(ConfigKey.of("wecom.push.enabled"));
    }

    @Test
    void 推送渠道是多选下拉() {
        assertEquals(ControlType.SELECT, ConfigKey.NOTIFY_CHANNELS.getControl().getType());
        assertTrue(ConfigKey.NOTIFY_CHANNELS.getControl().isMultiple(), "可以同时用企业微信和webhook兜底");
    }

    @Test
    void 模板文件覆盖全部声明项() throws Exception {
        Properties properties = new Properties();
        try (var in = new ClassPathResource("config/notify.properties").getInputStream();
             var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        for (ConfigKey key : ConfigKey.of(ConfigFile.NOTIFY)) {
            assertTrue(properties.containsKey(key.getKey()), "config/notify.properties 缺少配置项：" + key.getKey());
        }
    }
}
