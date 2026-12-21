package com.haruhi.botserver.features.chatsummary.model;

/**
 * 聊天总结中的发言人：name 为群名片，缺失时依次回退到昵称、QQ 号。
 */
public record ChatSummarySpeaker(long userId, String name, int messageCount) {
}
