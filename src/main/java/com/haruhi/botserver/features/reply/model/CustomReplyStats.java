package com.haruhi.botserver.features.reply.model;

import lombok.Data;

/**
 * 顶部统计口径。
 * <p>
 * 正则数全部按 {@code COUNT(DISTINCT regex)} 算，不受分页影响 —— 这正是老列表
 * "看不出有多少正则"的原因（老分页的 total 是回复条数）。
 */
@Data
public class CustomReplyStats {

    /**
     * 正则总数
     */
    private long regexTotal;

    /**
     * 至少有一条启用回复的正则数
     */
    private long enabledRegexTotal;

    /**
     * 整组全部启用的正则数
     */
    private long allEnabledRegexTotal;

    /**
     * 整组全部禁用的正则数
     */
    private long allDisabledRegexTotal;

    /**
     * 组内配置不一致的正则数（类型 / 范围 / @模式 / 群号任一维度有多个取值）
     */
    private long mixedRegexTotal;

    /**
     * 回复总条数（含禁用）
     */
    private long replyTotal;

    /**
     * 启用中的回复条数
     */
    private long enabledReplyTotal;
}
