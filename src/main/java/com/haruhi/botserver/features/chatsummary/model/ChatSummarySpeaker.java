package com.haruhi.botserver.features.chatsummary.model;

/**
 * 聊天总结中的发言人：uid 仅用于提示词输入/输出，避免把 QQ 号传给模型。
 */
public record ChatSummarySpeaker(String uid, long userId, String name, int messageCount) {
}
