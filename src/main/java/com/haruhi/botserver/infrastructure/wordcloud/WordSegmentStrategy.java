package com.haruhi.botserver.infrastructure.wordcloud;

import java.util.List;

/**
 * 词云分词策略
 * <p>
 * 不同实现分别对应一种分词引擎及其语料过滤规则，由 {@link WordSegmentStrategyFactory} 按配置切换。
 */
public interface WordSegmentStrategy {

    /**
     * 策略标识，与配置项 {@code wordcloud.segment.strategy} 的值对应
     */
    String code();

    /**
     * 对单条原始文本分词并过滤无效词
     *
     * @param text 原始文本
     * @return 有效词语列表，不会返回null
     */
    List<String> segment(String text);
}
