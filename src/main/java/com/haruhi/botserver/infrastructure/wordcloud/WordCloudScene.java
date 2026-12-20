package com.haruhi.botserver.infrastructure.wordcloud;

import com.haruhi.botserver.configuration.metadata.ConfigKey;
import lombok.Getter;

/**
 * 词云使用场景：不同场景可分别配置分词策略
 */
@Getter
public enum WordCloudScene {

    /** 群聊聊天记录词云 */
    GROUP("群词云", ConfigKey.WORD_CLOUD_GROUP_SEGMENT_STRATEGY),
    /** B站弹幕词云 */
    BULLET("弹幕词云", ConfigKey.WORD_CLOUD_BULLET_SEGMENT_STRATEGY);

    private final String displayName;
    private final ConfigKey strategyKey;

    WordCloudScene(String displayName, ConfigKey strategyKey) {
        this.displayName = displayName;
        this.strategyKey = strategyKey;
    }
}
