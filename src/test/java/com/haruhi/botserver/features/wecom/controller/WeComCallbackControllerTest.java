package com.haruhi.botserver.features.wecom.controller;

import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.wecom.support.WeComTestVectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 企业微信回调端点测试
 * <p>
 * 不启动 Spring 容器，用 standalone 的 MockMvc 验证路由、参数绑定与响应体格式。
 */
class WeComCallbackControllerTest {

    private static final String TIMESTAMP = "1409659589";
    private static final String NONCE = "263014780";

    private Path baseDir;

    @BeforeEach
    void setUp() throws Exception {
        baseDir = Files.createTempDirectory("wecom-callback-test");
        Path configDir = baseDir.resolve("config");
        Files.createDirectories(configDir);
        writeConfig(true);
        Configs.useConfigDirForTest(baseDir.toString());
    }

    @AfterEach
    void tearDown() {
        Configs.resetConfigDirForTest();
    }

    @Test
    void 验证通过时原样返回明文() throws Exception {
        String echostr = WeComTestVectors.encrypt(WeComTestVectors.AES_KEY, WeComTestVectors.CORP_ID,
                WeComTestVectors.OFFICIAL_PLAIN);
        String signature = WeComTestVectors.sha1(WeComTestVectors.TOKEN, TIMESTAMP, NONCE, echostr);

        mockMvc().perform(get("/api/wecom/callback")
                        .param("msg_signature", signature)
                        .param("timestamp", TIMESTAMP)
                        .param("nonce", NONCE)
                        .param("echostr", echostr))
                .andExpect(status().isOk())
                .andExpect(content().string(WeComTestVectors.OFFICIAL_PLAIN));
    }

    @Test
    void 签名不匹配时返回403() throws Exception {
        String echostr = WeComTestVectors.encrypt(WeComTestVectors.AES_KEY, WeComTestVectors.CORP_ID, "abc");
        MvcResult result = mockMvc().perform(get("/api/wecom/callback")
                        .param("msg_signature", "deadbeef")
                        .param("timestamp", TIMESTAMP)
                        .param("nonce", NONCE)
                        .param("echostr", echostr))
                .andExpect(status().isForbidden())
                .andReturn();
        Assertions.assertEquals("", result.getResponse().getContentAsString());
    }

    @Test
    void 未启用回调时返回404() throws Exception {
        writeConfig(false);
        Configs.reloadAll();
        String echostr = WeComTestVectors.encrypt(WeComTestVectors.AES_KEY, WeComTestVectors.CORP_ID, "abc");
        String signature = WeComTestVectors.sha1(WeComTestVectors.TOKEN, TIMESTAMP, NONCE, echostr);

        mockMvc().perform(get("/api/wecom/callback")
                        .param("msg_signature", signature)
                        .param("timestamp", TIMESTAMP)
                        .param("nonce", NONCE)
                        .param("echostr", echostr))
                .andExpect(status().isNotFound());
    }

    @Test
    void 配置缺失时返回500() throws Exception {
        writeConfig(true);
        Configs.reloadAll();
        // 清空 aes-key 模拟配置遗漏。必须显式写成空值：classpath 里的模板会作为兜底，
        // 文件里不出现该键的话会沿用模板值，测不到「配置缺失」这条分支
        Path file = baseDir.resolve("config").resolve("notify.properties");
        Files.writeString(file, "wecom.corp-id=" + WeComTestVectors.CORP_ID
                + "\nwecom.callback.enabled=true\nwecom.callback.token=" + WeComTestVectors.TOKEN
                + "\nwecom.callback.aes-key=\n", StandardCharsets.UTF_8);
        Configs.reloadAll();

        String echostr = WeComTestVectors.encrypt(WeComTestVectors.AES_KEY, WeComTestVectors.CORP_ID, "abc");
        String signature = WeComTestVectors.sha1(WeComTestVectors.TOKEN, TIMESTAMP, NONCE, echostr);

        mockMvc().perform(get("/api/wecom/callback")
                        .param("msg_signature", signature)
                        .param("timestamp", TIMESTAMP)
                        .param("nonce", NONCE)
                        .param("echostr", echostr))
                .andExpect(status().isInternalServerError());
    }

    private MockMvc mockMvc() {
        return MockMvcBuilders.standaloneSetup(new WeComCallbackController()).build();
    }

    private void writeConfig(boolean enabled) throws Exception {
        List<String> lines = new ArrayList<>();
        lines.add("wecom.corp-id=" + WeComTestVectors.CORP_ID);
        lines.add("wecom.callback.enabled=" + enabled);
        lines.add("wecom.callback.token=" + WeComTestVectors.TOKEN);
        lines.add("wecom.callback.aes-key=" + WeComTestVectors.AES_KEY);
        Files.write(baseDir.resolve("config").resolve("notify.properties"), lines, StandardCharsets.UTF_8);
    }
}
