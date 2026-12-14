package com.haruhi.botserver.features.ai.handler;

import com.alibaba.fastjson.JSON;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekClient;
import com.haruhi.botserver.features.ai.service.AiSessionService;
import com.haruhi.botserver.features.ai.support.prompt.RoleCardService;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@code ds} 命令的解析回归。
 * <p>
 * 三个曾经踩过的点：裸 {@code ds} 取不到参数会 NPE、{@code ds help} 不在候选值里导致静默、
 * {@code ds role 名称} 把第 0 个参数当成角色名。
 */
class DeepSeekCommandHandlerTest {

    @TempDir
    Path dir;

    private DeepSeekCommandHandler handler;
    private Bot bot;

    @BeforeEach
    void setUp() throws Exception {
        Path config = dir.resolve("config");
        Files.createDirectories(config);
        Files.writeString(config.resolve("bot.properties"), "bot.superusers=1\n");
        Files.writeString(config.resolve("ai.properties"), "ds.chat.persistence.enable=false\n");
        Configs.useConfigDirForTest(dir.toString());
        handler = new DeepSeekCommandHandler(
                new AiSessionService(null, null, null),
                new RoleCardService(),
                mock(DeepSeekClient.class));
        bot = mock(Bot.class);
    }

    @AfterEach
    void tearDown() {
        Configs.resetConfigDirForTest();
    }

    @Test
    @DisplayName("ds help：群里 at 机器人后回用法")
    void helpOnlyForSuperAdminInGroup() {
        assertTrue(handler.onMessage(bot, groupAtBot("  ds help")));
        assertTrue(lastReply().contains("ds role 名称"), "应回用法而不是静默");
    }

    @Test
    @DisplayName("裸 ds：参数数量不成立，不算命中，也不会 NPE")
    void bareCommandFallsThrough() {
        assertFalse(handler.onMessage(bot, groupAtBot("  ds")));
        verify(bot, never()).sendGroupMessage(any(), anyList());
    }

    @Test
    @DisplayName("ds role 名称：角色名取第 2 段，不是第 1 段")
    void roleNameComesFromSecondToken() {
        assertTrue(handler.onMessage(bot, groupAtBot("  ds role 不存在的角色")));
        assertTrue(lastReply().startsWith("角色不存在：不存在的角色"),
                "不能把 role 本身当角色名：" + lastReply());
    }

    @Test
    @DisplayName("角色名带空格：被参数数量校验拦下，不拿半截名字去查角色卡")
    void roleNameWithSpacesIsRejectedByArgCount() {
        assertFalse(handler.onMessage(bot, groupAtBot("  ds role 小 明")));
        verify(bot, never()).sendGroupMessage(any(), anyList());
    }

    @Test
    @DisplayName("拼错的子命令：alpha + oneOf 拦下后让位，不执行也不报错")
    void unknownSubCommandFallsThrough() {
        assertFalse(handler.onMessage(bot, groupAtBot("  ds 这个模型好用吗")));
        verify(bot, never()).sendGroupMessage(any(), anyList());
    }

    @Test
    @DisplayName("ds role list：只列清单，不回显角色不存在")
    void roleListShowsNames() {
        assertTrue(handler.onMessage(bot, groupAtBot("  ds role list")));
        assertTrue(lastReply().startsWith("可用角色："));
    }

    @Test
    @DisplayName("纯字母但不是子命令：oneOf 这一条拦下")
    void alphabeticButUnknownFallsThrough() {
        assertFalse(handler.onMessage(bot, groupAtBot("  ds reest")));
        verify(bot, never()).sendGroupMessage(any(), anyList());
    }

    @Test
    @DisplayName("dsfoo：别名后没有分隔符，按未知子命令让位")
    void aliasWithoutSeparatorFallsThrough() {
        assertFalse(handler.onMessage(bot, groupAtBot("  dsfoo")));
        verify(bot, never()).sendGroupMessage(any(), anyList());
    }

    private String lastReply() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<MessageHolder>> captor = ArgumentCaptor.forClass(List.class);
        verify(bot).sendGroupMessage(any(), captor.capture());
        return captor.getValue().get(0).getData().getText();
    }

    /**
     * 群消息：先 at 机器人，再一段文本。{@code getText(-1)} 只拼接 text 段，at 段不参与。
     */
    private static Message groupAtBot(String text) {
        String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"");
        return JSON.parseObject("""
                {"message_type":"group","self_id":2,"group_id":10,"user_id":1,"message_id":"m1",
                 "message":[{"type":"at","data":{"qq":"2"}},{"type":"text","data":{"text":"%s"}}]}
                """.formatted(escaped), Message.class);
    }
}
