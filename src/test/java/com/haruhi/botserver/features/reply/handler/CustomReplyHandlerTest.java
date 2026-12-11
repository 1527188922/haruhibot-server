package com.haruhi.botserver.features.reply.handler;

import com.haruhi.botserver.features.reply.model.AtBotModeEnum;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 入口形状 + {@code at_bot_mode} 判定。
 * <p>
 * 合并「捏」（必须 @ 任意人）之后，入口要放行「@别人 + 文本」，
 * 但 {@code forbidden} 不能因此开始命中带 at 的消息 —— 那会让线上原有配置的行为发生变化。
 */
class CustomReplyHandlerTest {

    private static final long SELF_ID = 1L;
    private static final String BOT = "1";

    private final CustomReplyHandler handler = new CustomReplyHandler();

    private static Message groupMessage(long sender, String selfId, List<MessageHolder> holders) {
        Message message = new Message();
        message.setMessageType("group");
        message.setGroupId(100L);
        message.setUserId(sender);
        message.setSelfId(Long.valueOf(selfId));
        message.setMessage(holders);
        return message;
    }

    private static Message privateMessage(long sender, String text) {
        Message message = new Message();
        message.setMessageType("private");
        message.setUserId(sender);
        message.setSelfId(SELF_ID);
        message.setMessage(MessageHolder.instanceText(text));
        return message;
    }

    private static List<MessageHolder> merge(List<MessageHolder>... lists) {
        List<MessageHolder> all = new ArrayList<>();
        for (List<MessageHolder> list : lists) {
            all.addAll(list);
        }
        return all;
    }

    private static Message atOtherThenText(long sender, String text) {
        return groupMessage(sender, String.valueOf(SELF_ID), merge(MessageHolder.instanceAt("20001"),
                MessageHolder.instanceText(text)));
    }

    private static Message atBotThenText(long sender, String text) {
        return groupMessage(sender, String.valueOf(SELF_ID), merge(MessageHolder.instanceAt(BOT),
                MessageHolder.instanceText(text)));
    }

    private static Message textOnly(long sender, String text) {
        return groupMessage(sender, String.valueOf(SELF_ID), MessageHolder.instanceText(text));
    }

    private static CustomReplySqlite reply(AtBotModeEnum mode) {
        CustomReplySqlite row = new CustomReplySqlite();
        row.setAtBotMode(mode.name());
        return row;
    }

    @Test
    void 入口放行_at别人加文本() {
        assertTrue(handler.admits(atOtherThenText(10L, "捏")));
        assertTrue(handler.admits(atBotThenText(10L, "捏")));
        assertTrue(handler.admits(textOnly(10L, "捏")));
        assertTrue(handler.admits(privateMessage(10L, "捏")));
    }

    @Test
    void 入口拒绝_带图片等非文本消息() {
        assertFalse(handler.admits(groupMessage(10L, String.valueOf(SELF_ID), List.of(
                MessageHolder.instanceImage("a.jpg")))));
        assertFalse(handler.admits(groupMessage(10L, String.valueOf(SELF_ID), merge(
                MessageHolder.instanceAt("20001"),
                MessageHolder.instanceText("捏"),
                List.of(MessageHolder.instanceImage("a.jpg"))))));
    }

    @Test
    void atAny_必须at到某个人且不是自己() {
        CustomReplySqlite row = reply(AtBotModeEnum.atAny);
        assertTrue(handler.atBotPass(atOtherThenText(10L, "捏"), row), "@别人 通过");
        assertTrue(handler.atBotPass(atBotThenText(10L, "捏"), row), "@机器人 也通过（与旧捏一致）");
        assertTrue(handler.atBotPass(groupMessage(10L, String.valueOf(SELF_ID),
                merge(MessageHolder.instanceAtAll(), MessageHolder.instanceText("捏"))), row), "@全体 通过");
        assertFalse(handler.atBotPass(textOnly(10L, "捏"), row), "没有 at 不通过");
        assertFalse(handler.atBotPass(groupMessage(10L, String.valueOf(SELF_ID),
                merge(MessageHolder.instanceAt("10"), MessageHolder.instanceText("捏"))), row),
                "@自己 不通过");
        assertTrue(handler.atBotPass(privateMessage(10L, "捏"), row), "私聊没有 at 概念，放行");
    }

    @Test
    void forbidden_收紧成不能有任何at段() {
        CustomReplySqlite row = reply(AtBotModeEnum.forbidden);
        assertTrue(handler.atBotPass(textOnly(10L, "捏"), row));
        assertFalse(handler.atBotPass(atOtherThenText(10L, "捏"), row), "放开入口后也不能命中 @别人");
        assertFalse(handler.atBotPass(atBotThenText(10L, "捏"), row));
        assertTrue(handler.atBotPass(privateMessage(10L, "捏"), row));
    }

    @Test
    void required_仍然只认at机器人() {
        CustomReplySqlite row = reply(AtBotModeEnum.required);
        assertTrue(handler.atBotPass(atBotThenText(10L, "捏"), row));
        assertFalse(handler.atBotPass(atOtherThenText(10L, "捏"), row));
        assertFalse(handler.atBotPass(textOnly(10L, "捏"), row));
        assertTrue(handler.atBotPass(privateMessage(10L, "捏"), row));
    }

    @Test
    void optional_任意形状都放行() {
        CustomReplySqlite row = reply(AtBotModeEnum.optional);
        assertTrue(handler.atBotPass(atBotThenText(10L, "捏"), row));
        assertTrue(handler.atBotPass(atOtherThenText(10L, "捏"), row));
        assertTrue(handler.atBotPass(textOnly(10L, "捏"), row));
        assertTrue(handler.atBotPass(privateMessage(10L, "捏"), row));
    }

    @Test
    void 空值按默认required处理() {
        CustomReplySqlite row = new CustomReplySqlite();
        assertTrue(handler.atBotPass(atBotThenText(10L, "捏"), row));
        assertFalse(handler.atBotPass(textOnly(10L, "捏"), row));
    }
}
