package com.haruhi.botserver.features.reply.model;

import lombok.Data;

/**
 * 分组属性的聚合行：同一个 regex 下，一种
 * （消息类型 + 触发范围 + @模式 + 群号）组合出现了多少次。
 * <p>
 * 列表页只查当前页的正则，用这些行在 Java 里拼出"出现过哪些取值"以及"是否混合"，
 * 不用 GROUP_CONCAT：group_ids 本身就是逗号分隔的，拼起来会串味。
 */
@Data
public class CustomReplyGroupAttr {

    private String regex;
    /**
     * 可能为空串（老数据没写 cq_type），归一成 text 的动作放在 Java 里做
     */
    private String cqType;
    private String messageType;
    private String atBotMode;
    private String groupIds;
    /**
     * 这个组合的条数
     */
    private Integer cnt;
}
