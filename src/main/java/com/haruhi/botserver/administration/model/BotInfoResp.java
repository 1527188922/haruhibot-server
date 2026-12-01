package com.haruhi.botserver.administration.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 当前连接的机器人信息
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class BotInfoResp implements Serializable {

    /**
     * 机器人qq号
     */
    private Long id;

    /**
     * 机器人昵称
     */
    private String name;

    /**
     * 头像地址
     */
    private String avatarUrl;

    /**
     * 最近一条上下线记录的事件子类型 connect/enable/disable
     */
    private String lastSubType;

    /**
     * 最近一条上下线记录的事件描述
     */
    private String lastEventText;

    /**
     * 最近一条上下线记录的事件时间（毫秒时间戳）
     */
    private Long lastEventTime;

    /**
     * 最近一条记录是否为在线事件
     */
    private Boolean lastOnline;

    /**
     * 连接时长（秒）。
     * 最近记录为在线事件时为已连接时长，为离线事件时为上一次连接的持续时长，无记录时为null
     */
    private Long connectSeconds;
}
