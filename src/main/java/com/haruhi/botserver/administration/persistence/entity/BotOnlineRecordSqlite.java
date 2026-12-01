package com.haruhi.botserver.administration.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.haruhi.botserver.infrastructure.persistence.DataBaseConst;
import lombok.Data;

/**
 * 机器人QQ在线/离线记录，数据来源为 meta_event lifecycle 事件
 */
@Data
@TableName(value = DataBaseConst.T_BOT_ONLINE_RECORD)
public class BotOnlineRecordSqlite {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * 机器人qq号
     */
    private Long selfId;

    /**
     * websocket会话id，仅用于同一连接内的重复事件去重
     */
    private String sessionId;

    /**
     * 事件子类型 connect/enable/disable
     */
    private String subType;

    /**
     * 事件发生时间（毫秒时间戳）
     */
    private Long eventTime;

    /**
     * 原始上报payload
     */
    private String raw;

    private String createTime;
}
