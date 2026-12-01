package com.haruhi.botserver.administration.model;

import com.haruhi.botserver.shared.model.PageReq;
import lombok.Data;

/**
 * 机器人上下线记录查询条件
 */
@Data
public class BotOnlineRecordQueryReq extends PageReq {

    /**
     * 机器人qq号
     */
    private Long selfId;

    /**
     * 事件子类型 connect/enable/disable
     */
    private String subType;

    /**
     * 事件时间范围起（毫秒时间戳）
     */
    private Long startTime;

    /**
     * 事件时间范围止（毫秒时间戳）
     */
    private Long endTime;
}
