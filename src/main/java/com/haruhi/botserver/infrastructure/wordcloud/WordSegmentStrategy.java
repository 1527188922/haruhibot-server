package com.haruhi.botserver.infrastructure.wordcloud;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 词云分词策略
 * <p>
 * 不同实现分别对应一种分词引擎及其语料过滤规则，由 {@link WordSegmentStrategyFactory} 按场景配置切换。
 */
public interface WordSegmentStrategy {

    /**
     * 策略标识，与配置项 {@code wordcloud.segment.strategy.*} 的值对应
     */
    String code();

    /**
     * 分词前的统一前置处理：先执行公共前置处理，再执行策略自身的额外前置处理
     *
     * @param text 原始文本
     * @return 处理后的文本，不会返回null
     */
    default String preprocess(String text) {
        return extraPreprocess(WordCloudUtil.commonPreprocess(text));
    }

    /**
     * 策略自身的额外前置处理，入参已执行公共前置处理；默认原样返回
     *
     * @param text 已完成公共前置处理的文本
     * @return 策略额外处理后的文本，不会返回null
     */
    default String extraPreprocess(String text) {
        return text;
    }

    /**
     * 排除词集合：分词结果过滤时需要剔除的词
     *
     * @return 排除词集合，不会返回null；默认空集合表示不额外排除
     */
    default Set<String> exclusionWords() {
        return Collections.emptySet();
    }

    /**
     * 对单条原始文本分词并过滤无效词
     *
     * @param text 原始文本
     * @return 有效词语列表，不会返回null
     */
    List<String> segment(String text);

    /**
     * 批量分词并过滤无效词
     * <p>
     * 实现必须保证每条文本独立处理，禁止把多条文本拼接成一条再分词（避免句间边界被识别成一个词）。
     * 默认实现逐条调用 {@link #segment(String)}；远程批量接口策略可重写为一次发送多条文本。
     *
     * @param texts 原始文本列表
     * @return 所有文本的有效词合并结果，保持输入顺序
     */
    default List<String> segmentBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        for (String text : texts) {
            List<String> words = segment(text);
            if (words != null && !words.isEmpty()) {
                result.addAll(words);
            }
        }
        return result;
    }

    /**
     * 是否由策略自身接管批量调度
     * <p>
     * 远程批量接口返回 true，{@link WordSlicesTask} 会直接把整批文本交给 {@link #segmentBatch(List)}，
     * 而不是按线程拆批逐条处理。
     */
    default boolean handlesBatch() {
        return false;
    }
}
