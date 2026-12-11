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
     * @ 要求，等价 AtBotModeEnum：required/optional/atAny/forbidden
     */
    private String atBotMode;
    /**
     * 触发范围：group / private，为空表示不筛选
     */
    private String messageType;

    /**
     * 状态：0 启用 / 1 禁用，为空表示不筛选（启用禁用的都返回）。
     * 字段名沿用库里的 deleted，语义已改成启用开关
     */
    private Integer deleted;
}
