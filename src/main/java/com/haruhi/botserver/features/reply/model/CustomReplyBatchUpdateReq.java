package com.haruhi.botserver.features.reply.model;

import lombok.Data;

import java.util.List;

/**
 * 整组批量修改的请求体。
 * <p>
 * 刻意<b>只有</b>这三个字段：整组修改不允许碰回复内容、消息类型、文件、群号
 * （群号逐条不同，整组覆盖会把差异抹平）。用独立模型而不是复用实体，
 * 从类型上保证"就算前端多传了 reply 也改不进去"。
 * <p>
 * 字段为 null 表示"这一项不修改"，所以三项都为 null 的请求应当在入口就被拒绝。
 */
@Data
public class CustomReplyBatchUpdateReq {

    /**
     * 作用范围：这些正则下的所有回复
     */
    private List<String> regexList;

    /**
     * 触发范围：all（群聊+私聊，落库为 null）/ group / private；null 表示不修改
     */
    private String messageType;

    /**
     * @机器人 要求：required / optional / forbidden；null 表示不修改
     */
    private String atBotMode;

    /**
     * 状态：0 启用 / 1 禁用；null 表示不修改
     */
    private Integer deleted;

    public boolean isEmpty() {
        return messageType == null && atBotMode == null && deleted == null;
    }
}
