package com.haruhi.botserver.infrastructure.wordcloud;

import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 词云分词策略工厂
 * <p>
 * 按场景（群词云 / 弹幕词云）取对应配置的策略，每次取策略时实时读取 {@link ConfigKey}，
 * 因此在 WebUI 配置管理页切换策略后，下一次生成词云立即使用新策略，无需重启，也无需额外监听配置变更。
 */
@Slf4j
public final class WordSegmentStrategyFactory {

    /** 本地 HanLP（默认） */
    public static final String STRATEGY_HANLP = "hanlp";
    /** HanLP 2.x RESTful */
    public static final String STRATEGY_HANLP2 = "hanlp2";
    /** 旧版 mmseg4j */
    public static final String STRATEGY_MMSEG = "mmseg";
    /** DeepSeek JSON 分词 */
    public static final String STRATEGY_DEEPSEEK = "deepseek";
    /** 本地重复子串提取 */
    public static final String STRATEGY_REPEAT = "repeat";

    private static final Map<String, WordSegmentStrategy> STRATEGIES;

    static {
        Map<String, WordSegmentStrategy> map = new LinkedHashMap<>();
        register(map, new HanlpWordSegmentStrategy());
        register(map, new HanlpRestfulWordSegmentStrategy());
        register(map, new DeepSeekWordSegmentStrategy());
        register(map, new MmsegWordSegmentStrategy());
        register(map, new RepeatWordSegmentStrategy());
        STRATEGIES = Collections.unmodifiableMap(map);
    }

    private WordSegmentStrategyFactory() {
    }

    private static void register(Map<String, WordSegmentStrategy> map, WordSegmentStrategy strategy) {
        map.put(strategy.code(), strategy);
    }

    /**
     * 按场景配置取分词策略
     */
    public static WordSegmentStrategy getStrategy(WordCloudScene scene) {
        WordCloudScene target = scene == null ? WordCloudScene.GROUP : scene;
        String code = Configs.getStr(target.getStrategyKey(), STRATEGY_HANLP);
        return getStrategy(code);
    }

    /**
     * 按策略标识取分词策略，未知标识回退到默认策略（本地 HanLP）
     */
    public static WordSegmentStrategy getStrategy(String code) {
        String key = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        WordSegmentStrategy strategy = STRATEGIES.get(key);
        if (strategy == null) {
            log.warn("未知的词云分词策略[{}]，回退到默认策略[{}]", code, STRATEGY_HANLP);
            return STRATEGIES.get(STRATEGY_HANLP);
        }
        return strategy;
    }
}
