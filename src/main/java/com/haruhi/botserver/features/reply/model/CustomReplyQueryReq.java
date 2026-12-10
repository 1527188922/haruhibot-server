package com.haruhi.botserver.features.reply.model;

import com.haruhi.botserver.shared.model.PageReq;
import lombok.Data;

/**
 * 自定义回复管理端查询条件
 */
@Data
public class CustomReplyQueryReq extends PageReq {

    private String regex;
    private String reply;
    /**
     * 消息类型，等价 MessageHolderTypeEnum：text/image/video/record
     */
    private String cqType;
    /**
     * @机器人 要求，等价 AtBotModeEnum：required/optional/forbidden
     */
    private String atBotMode;
    /**
     * 触发范围：group / private，为空表示不筛选
     */
    private String messageType;
}
