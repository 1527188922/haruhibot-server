package com.haruhi.botserver.features.reply.model;

import lombok.Data;

import java.util.List;

/**
 * 整组批量修改的请求体。
 * <p>
 * 刻意<b>只有</b>这四项：整组修改不允许碰回复内容、消息类型（text/image/...）、文件。
 * 用独立模型而不是复用实体，从类型上保证"就算前端多传了 reply 也改不进去"。
 * <p>
 * 字段为 null 表示"这一项不修改"，所以四项都为 null 的请求应当在入口就被拒绝。
 * {@link #groupIds} 是个例外：它用 {@link #GROUP_IDS_ALL} 表达"清空成不限群"，
 * 因为 null 已经被"不修改"占用了，没有第三个值可以表示"置空"。
 */
@Data
public class CustomReplyBatchUpdateReq {

    /**
     * groupIds 的哨兵值：清空群号限制（落库为 null = 所有群都生效）。
     * 与 {@code messageType="all"} 表达"群聊+私聊"是同一套约定。
     */
    public static final String GROUP_IDS_ALL = "all";

    /**
     * 作用范围：这些正则下的所有回复
     */
    private List<String> regexList;

    /**
     * 触发范围：all（群聊+私聊，落库为 null）/ group / private；null 表示不修改
     */
    private String messageType;

    /**
     * @ 要求：required / optional / atAny / forbidden；null 表示不修改
     */
    private String atBotMode;

    /**
     * 状态：0 启用 / 1 禁用；null 表示不修改
     */
    private Integer deleted;

    /**
     * 指定群：逗号分隔的群号（会去重、校验纯数字）；
     * null 表示不修改，{@link #GROUP_IDS_ALL} 表示清空成不限群
     */
    private String groupIds;

    public boolean isEmpty() {
        return messageType == null && atBotMode == null && deleted == null && groupIds == null;
    }
}
