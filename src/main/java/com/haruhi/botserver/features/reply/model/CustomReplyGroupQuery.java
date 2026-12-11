package com.haruhi.botserver.features.reply.model;

import lombok.Data;

/**
 * 传给 Mapper 的分组查询参数。
 * <p>
 * 和 {@link CustomReplyGroupQueryReq} 分开的原因：
 * <ul>
 *     <li>{@code %}/{@code _} 的转义在 Java 里做好再传，SQL 里只留 {@code ESCAPE '!'}；</li>
 *     <li>limit/offset 由服务层按分页参数算好，SQL 不依赖分页插件（分组分页的 count 得自己算）。</li>
 * </ul>
 */
@Data
public class CustomReplyGroupQuery {

    /**
     * 已转义并包好 % 的正则匹配串，null 表示不筛选
     */
    private String regexPattern;

    /**
     * 已转义并包好 % 的回复内容匹配串，null 表示不筛选
     */
    private String replyPattern;

    private String cqType;
    /**
     * all 表示"群聊+私聊"，即库里的空值
     */
    private String messageType;
    private String atBotMode;
    /**
     * all_on / partial / all_off
     */
    private String status;
    /**
     * regex / replyCount / recent
     */
    private String orderBy;

    private int limit;
    private int offset;
}
