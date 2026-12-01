package com.haruhi.botserver.administration.model;

import lombok.Data;

import java.io.Serializable;

/**
 * 机器人上下线记录展示对象
 */
@Data
public class BotOnlineRecordResp implements Serializable {

    private Long id;

    /**
     * 机器人qq号
     */
    private Long selfId;

    /**
     * QQ头像地址
     */
    private String avatarUrl;

    private String sessionId;

    private String subType;

    /**
     * 事件子类型的中文描述
     */
    private String eventText;

    /**
     * 该事件是否为在线事件（connect/enable 为 true，disable 为 false）
     */
    private Boolean online;

    /**
     * 事件发生时间（毫秒时间戳）
     */
    private Long eventTime;

    private String createTime;

    /**
     * 原始上报payload
     */
    private String raw;
}
