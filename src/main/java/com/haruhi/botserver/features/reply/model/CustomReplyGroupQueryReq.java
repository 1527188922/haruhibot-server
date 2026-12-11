package com.haruhi.botserver.features.reply.model;

import com.haruhi.botserver.shared.model.PageReq;
import lombok.Data;

/**
 * 正则视图的查询条件。
 * <p>
 * 所有筛选都是<b>组级</b>语义：组内任意一条满足就算命中，但返回的
 * {@code replyCount / enabledCount} 仍然是整组的真实条数 —— 所以 SQL 里用 EXISTS
 * 而不是直接 WHERE，否则"按回复内容搜索"会把回复数算成命中数。
 */
@Data
public class CustomReplyGroupQueryReq extends PageReq {

    /**
     * 正则关键字，模糊匹配（% _ 会被转义）
     */
    private String regex;

    /**
     * 回复内容 / 文件路径关键字，组内任意一条命中即算该组命中
     */
    private String reply;

    /**
     * 消息类型，等价 MessageHolderTypeEnum：text/image/video/record
     */
    private String cqType;

    /**
     * 触发范围：all（群聊+私聊）/ group / private
     */
    private String messageType;

    /**
     * @ 要求，等价 AtBotModeEnum：required/optional/atAny/forbidden
     */
    private String atBotMode;

    /**
     * 组状态：all_on（全部启用）/ partial（部分启用）/ all_off（全部禁用）
     */
    private String status;

    /**
     * 排序：regex（默认，按正则升序）/ replyCount（回复数倒序）/ recent（最近新增）
     */
    private String orderBy;
}
