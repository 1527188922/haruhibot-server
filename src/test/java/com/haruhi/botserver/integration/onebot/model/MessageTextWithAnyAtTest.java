package com.haruhi.botserver.integration.onebot.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Message#isTextWithAnyAtMsg()}：群聊「@别人 + 文本」的放行口径。
 * <p>
 * 自定义回复要表达「必须 @ 任意人」（原来是捏 handler 的触发条件），
 * 入口不能再要求 at 段必须是机器人。
 */
class MessageTextWithAnyAtTest {

    private static Message messageOf(List<MessageHolder> holders) {
        Message message = new Message();
        message.setMessage(holders);
        return message;
    }

    private static List<MessageHolder> merge(List<MessageHolder>... lists) {
        List<MessageHolder> all = new ArrayList<>();
        for (List<MessageHolder> list : lists) {
            all.addAll(list);
        }
        return all;
    }

    @Test
    void at他人加文本_通过() {
        Message message = messageOf(merge(MessageHolder.instanceAt("20001"), MessageHolder.instanceText("捏")));
        assertTrue(message.isTextWithAnyAtMsg());
        assertFalse(message.isTextAndAtBotMsg(), "老的判定仍然只认 @机器人");
        assertFalse(message.isTextOrAtBotMsg(), "isTextOrAtBotMsg 明确不放行 at 别人");
    }

    @Test
    void at全体加文本_通过() {
        assertTrue(messageOf(merge(MessageHolder.instanceAtAll(), MessageHolder.instanceText("捏")))
                .isTextWithAnyAtMsg());
    }

    @Test
    void at机器人加文本_通过() {
        assertTrue(messageOf(merge(MessageHolder.instanceAt("1"), MessageHolder.instanceText("捏")))
                .isTextWithAnyAtMsg());
    }

    @Test
    void 顺序不限_通过() {
        assertTrue(messageOf(merge(MessageHolder.instanceText("捏"), MessageHolder.instanceAt("20001")))
                .isTextWithAnyAtMsg());
    }

    @Test
    void 没有at段_不通过() {
        assertFalse(messageOf(MessageHolder.instanceText("捏")).isTextWithAnyAtMsg());
    }

    @Test
    void 只有at没有文本_不通过() {
        assertFalse(messageOf(MessageHolder.instanceAt("20001")).isTextWithAnyAtMsg());
        assertFalse(messageOf(merge(MessageHolder.instanceAt("20001"), MessageHolder.instanceText("   ")))
                .isTextWithAnyAtMsg(), "空白文本不算");
    }

    @Test
    void 夹带其他类型_不通过() {
        assertFalse(messageOf(merge(MessageHolder.instanceAt("20001"),
                        MessageHolder.instanceText("捏"),
                        List.of(MessageHolder.instanceImage("a.jpg"))))
                .isTextWithAnyAtMsg());
    }

    @Test
    void 空消息_不通过() {
        assertFalse(new Message().isTextWithAnyAtMsg());
        assertFalse(messageOf(new ArrayList<>()).isTextWithAnyAtMsg());
    }
}
