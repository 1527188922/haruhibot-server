package com.haruhi.botserver.features.xparse.model;

import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * 推文解析结果：文本 + 媒体列表
 */
public record TweetParseResult(String url, String text, List<TweetMedia> medias) {

    /**
     * 文本为空且没有任何媒体
     */
    public boolean isEmpty() {
        return StringUtils.isBlank(text) && (medias == null || medias.isEmpty());
    }
}
