package com.haruhi.botserver.features.xparse.handler;

import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 推文解析站点工厂
 * <p>
 * 当前使用哪个站点直接在这里硬编码，切换站点只改 {@link #ACTIVE_SITE} 一行
 */
@Component
public class TweetParseProviderFactory {

    /**
     * 当前使用的解析站点
     */
    private static final TweetParseSiteType ACTIVE_SITE = TweetParseSiteType.X2TWITTER;

    private final Map<TweetParseSiteType, TweetParseProvider> providerMap = new EnumMap<>(TweetParseSiteType.class);

    public TweetParseProviderFactory(List<TweetParseProvider> providers) {
        for (TweetParseProvider provider : providers) {
            TweetParseProvider oldProvider = providerMap.put(provider.type(), provider);
            if (oldProvider != null) {
                throw new IllegalStateException("Duplicate tweet parse provider: " + provider.type());
            }
        }
    }

    public TweetParseProvider getActiveProvider() {
        TweetParseProvider provider = providerMap.get(ACTIVE_SITE);
        if (provider == null) {
            throw new IllegalStateException("Tweet parse provider not found: " + ACTIVE_SITE);
        }
        return provider;
    }
}
