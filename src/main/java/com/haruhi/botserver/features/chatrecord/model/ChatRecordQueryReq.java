package com.haruhi.botserver.features.chatrecord.model;

import com.haruhi.botserver.shared.model.PageReq;

import lombok.Data;

import java.util.List;

@Data
public class ChatRecordQueryReq extends PageReq {

    private String content;
    private String messageType;
    private Long userId;
    private List<Long> userIds;
    private Long groupId;
    private String nickName;
    private String card;
    private Long selfId;
    private Long chatId;
    private Long targetId;//对话人 私聊查询时使用

    // yyyy-MM-dd HH:mm:ss
    private List<String> datetimerange;

    // yyyy-MM-dd HH:mm:ss
    private String startTime;
    private String endTime;
    private String sort = "desc";

    // 是否统计总数，默认不统计
    private Boolean needCount = false;
}
