package com.haruhi.botserver.infrastructure.wordcloud;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekChatResponse;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekClient;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeepSeekWordSegmentStrategyTest {

    @TempDir
    Path dir;

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(dir.resolve("config"));
        Files.writeString(dir.resolve("config/ai.properties"), "ds.api.key=test-key\n");
        Files.writeString(dir.resolve("config/wordcloud.properties"), "");
        Configs.useConfigDirForTest(dir.toString());
    }

    @AfterEach
    void tearDown() {
        Configs.resetConfigDirForTest();
    }

    private static DeepSeekChatResponse response(String content, String finishReason) {
        DeepSeekChatResponse response = new DeepSeekChatResponse();
        response.setContent(content);
        response.setFinishReason(finishReason);
        return response;
    }

    @Test
    void 去重分词并按硬规则过滤和展开频次() {
        DeepSeekClient client = mock(DeepSeekClient.class);
        when(client.chat(anyList(), anyString(), any(), anyDouble())).thenReturn(response("""
                {"results":[
                  {"id":2,"words":[]},
                  {"id":1,"words":["原神","新版本","好玩","的","123","不存在的词","原神"]}
                ]}""", "stop"));

        DeepSeekWordSegmentStrategy strategy = new DeepSeekWordSegmentStrategy(client);
        List<String> words = strategy.segmentBatch(List.of("原神新版本真好玩哈哈哈", "原神新版本真好玩哈哈哈", "  ", "123"));

        assertEquals(List.of("原神", "新版本", "好玩", "原神", "新版本", "好玩"), words);

        ArgumentCaptor<List<DeepSeekMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(client).chat(messagesCaptor.capture(), anyString(), eq(2048), eq(0.0));
        List<DeepSeekMessage> sent = messagesCaptor.getValue();
        assertEquals(2, sent.size());
        assertTrue(sent.get(0).getContent().contains("json"));
        JSONObject payload = JSON.parseObject(sent.get(1).getContent());
        JSONArray texts = payload.getJSONArray("texts");
        assertEquals(2, texts.size());
        assertEquals(1, texts.getJSONObject(0).getInteger("id"));
        assertEquals("原神新版本真好玩哈哈哈", texts.getJSONObject(0).getString("text"));
        assertEquals(2, texts.getJSONObject(1).getInteger("id"));
        assertEquals("123", texts.getJSONObject(1).getString("text"));
    }

    @Test
    void 输出被截断时拆批重试() {
        DeepSeekClient client = mock(DeepSeekClient.class);
        when(client.chat(anyList(), anyString(), any(), anyDouble())).thenReturn(
                response("{\"results\":[", "length"),
                response("{\"results\":[{\"id\":1,\"words\":[\"原神\"]}]}", "stop"),
                response("{\"results\":[{\"id\":1,\"words\":[\"好玩\"]}]}", "stop"));

        DeepSeekWordSegmentStrategy strategy = new DeepSeekWordSegmentStrategy(client);
        List<String> words = strategy.segmentBatch(List.of("原神", "好玩"));

        assertEquals(List.of("原神", "好玩"), words);
        verify(client, times(3)).chat(anyList(), anyString(), any(), anyDouble());
    }

    @Test
    void 返回非法JSON时带修复指令重试一次() {
        DeepSeekClient client = mock(DeepSeekClient.class);
        when(client.chat(anyList(), anyString(), any(), anyDouble())).thenReturn(
                response("这不是json", "stop"),
                response("{\"results\":[{\"id\":1,\"words\":[\"原神\"]}]}", "stop"));

        DeepSeekWordSegmentStrategy strategy = new DeepSeekWordSegmentStrategy(client);
        assertEquals(List.of("原神"), strategy.segment("原神"));

        ArgumentCaptor<List<DeepSeekMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(client, times(2)).chat(messagesCaptor.capture(), anyString(), any(), anyDouble());
        List<DeepSeekMessage> repairMessages = messagesCaptor.getAllValues().get(1);
        assertEquals(4, repairMessages.size());
        assertEquals("assistant", repairMessages.get(2).getRole());
        assertEquals("user", repairMessages.get(3).getRole());
        assertTrue(repairMessages.get(3).getContent().contains("json"));
    }

    @Test
    void 单条文本结果始终不合法时抛出异常() {
        DeepSeekClient client = mock(DeepSeekClient.class);
        when(client.chat(anyList(), anyString(), any(), anyDouble()))
                .thenReturn(response("{\"results\":[]}", "stop"));

        DeepSeekWordSegmentStrategy strategy = new DeepSeekWordSegmentStrategy(client);
        assertThrows(IllegalStateException.class, () -> strategy.segment("原神"));
        verify(client, times(2)).chat(anyList(), anyString(), any(), anyDouble());
    }

    @Test
    void 未配置apikey时给出明确提示() throws Exception {
        Files.writeString(dir.resolve("config/ai.properties"), "ds.api.key=\n");
        Configs.useConfigDirForTest(dir.toString());
        DeepSeekClient client = mock(DeepSeekClient.class);

        DeepSeekWordSegmentStrategy strategy = new DeepSeekWordSegmentStrategy(client);
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> strategy.segment("原神"));
        assertTrue(error.getMessage().contains("ds.api.key"));
    }
}
