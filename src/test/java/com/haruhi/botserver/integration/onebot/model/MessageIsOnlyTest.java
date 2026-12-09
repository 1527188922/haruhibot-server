package com.haruhi.botserver.integration.onebot.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageIsOnlyTest {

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
    void 文本加图片_顺序不限_均通过() {
        assertTrue(messageOf(merge(MessageHolder.instanceText("看这个"), List.of(MessageHolder.instanceImage("a.jpg"))))
                .isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));
        assertTrue(messageOf(merge(List.of(MessageHolder.instanceImage("a.jpg")), MessageHolder.instanceText("看这个")))
                .isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));
    }

    @Test
    void 缺少任一指定类型_不通过() {
        Message onlyText = messageOf(MessageHolder.instanceText("看这个"));
        assertFalse(onlyText.isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));

        Message onlyImage = messageOf(List.of(MessageHolder.instanceImage("a.jpg")));
        assertFalse(onlyImage.isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));
    }

    @Test
    void 夹带未指定类型_不通过() {
        Message message = messageOf(merge(MessageHolder.instanceText("看这个"),
                List.of(MessageHolder.instanceImage("a.jpg")),
                MessageHolder.instanceFace("1", 1)));
        assertFalse(message.isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));
    }

    @Test
    void 同类型可重复_不要求数量相等() {
        Message message = messageOf(merge(MessageHolder.instanceText("a", "b", "c"),
                List.of(MessageHolder.instanceImage("a.jpg"))));
        assertTrue(message.isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));

        Message textOnly = messageOf(MessageHolder.instanceText("a", "b"));
        assertTrue(textOnly.isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.text));
    }

    @Test
    void 指定类型全部命中且无多余_三类型也通过() {
        Message message = messageOf(merge(MessageHolder.instanceReply("m1"),
                MessageHolder.instanceText("你好"),
                List.of(MessageHolder.instanceImage("a.jpg"))));
        assertTrue(message.isOnly(MessageHolderTypeEnum.reply, MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));
        assertFalse(message.isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));
    }

    @Test
    void 非法入参返回false() {
        Message message = messageOf(MessageHolder.instanceText("a"));
        assertFalse(message.isOnly());
        assertFalse(message.isOnly(new MessageHolderTypeEnum[0]));
        assertFalse(message.isOnly(Collections.emptyList()));
        assertFalse(message.isOnly(MessageHolderTypeEnum.text, null));
        assertFalse(new Message().isOnly(MessageHolderTypeEnum.text));
        assertFalse(new Message().isOnly(MessageHolderTypeEnum.text, MessageHolderTypeEnum.image));
        assertFalse(messageOf(new ArrayList<>()).isOnly(MessageHolderTypeEnum.text));
    }

    @Test
    void 集合入参与单类型入参保持兼容() {
        Message textOnly = messageOf(MessageHolder.instanceText("a"));
        assertTrue(textOnly.isOnly(Arrays.asList(MessageHolderTypeEnum.text)));
        assertTrue(textOnly.isTextMsgOnly());
        assertTrue(textOnly.isOnly(MessageHolderTypeEnum.text));
        assertFalse(textOnly.isOnly(MessageHolderTypeEnum.image));

        Message picOnly = messageOf(List.of(MessageHolder.instanceImage("a.jpg")));
        assertTrue(picOnly.isPicMsgOnly());
        assertFalse(picOnly.isTextMsgOnly());
    }
}
