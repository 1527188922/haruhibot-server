package com.haruhi.botserver.features.weibo.model;

import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * 微博解析结果：文本 + 媒体列表（图片在前、视频在后）
 */
public record WeiboParseResult(String id, String url, String text, List<WeiboMedia> medias) {

    /**
     * 文本为空且没有任何媒体
     */
    public boolean isEmpty() {
        return StringUtils.isBlank(text) && (medias == null || medias.isEmpty());
    }
}
