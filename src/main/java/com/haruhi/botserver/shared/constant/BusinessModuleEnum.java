package com.haruhi.botserver.shared.constant;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum BusinessModuleEnum {
    SYSTEM("系统"),
    DATABASE("数据库管理"),
    LOG_MONITOR("日志监控"),
    BOT_WS("机器人WebSocket"),
    CHAT_RECORD("聊天记录"),
    WORD_STRIP("词条"),
    CUSTOM_REPLY("自定义回复"),
    PIXIV("Pixiv"),
    IMAGE_SEARCH("识图"),
    BILIBILI("B站相关"),
    MUSIC("点歌"),
    NEWS("新闻"),
    JMCOMIC("jmcomic"),
    JOB("定时任务"),
    AUTH("认证"),
    MSG_HANDLE("QQ消息处理"),
    AI_CHAT("AI聊天"),
    HTML_TO_IMAGE("HTML转图片"),
    EXPRESS("快递查询"),
    WECOM("企业微信"),
    NOTIFY("消息推送"),
    WORD_CLOUD("词云"),
    CHAT_SUMMARY("聊天总结"),
    X_PARSE("x推文解析"),
    WEIBO_PARSE("微博解析"),
    ;

    private final String name;
}
