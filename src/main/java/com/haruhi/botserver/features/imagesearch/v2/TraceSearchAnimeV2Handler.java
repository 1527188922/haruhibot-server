package com.haruhi.botserver.features.imagesearch.v2;

import com.haruhi.botserver.bot.flow.FlowEngine;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProviderFactory;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProviderType;
import com.haruhi.botserver.shared.constant.RegexEnum;
import org.springframework.stereotype.Component;

/**
 * 搜番 v2（流程版）。
 * <p>
 * <b>启用前请注释掉旧的 {@code TraceSearchAnimeHandler} 上的 {@code @Component}。</b>
 * 权重相同，同时注册会启动失败。
 */
//@Component
public class TraceSearchAnimeV2Handler extends AbstractImageSearchV2Handler {

    public TraceSearchAnimeV2Handler(final FlowEngine flowEngine,
                                     final ImageSearchProviderFactory imageSearchProviderFactory) {
        super(flowEngine, imageSearchProviderFactory, "imagesearch-anime");
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_750.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_750.getName();
    }

    @Override
    protected String regex() {
        return RegexEnum.SEARCH_ANIME.getValue();
    }

    @Override
    protected ImageSearchProviderType providerType() {
        return ImageSearchProviderType.TRACE_MOE;
    }

    @Override
    protected String startSearchMessage() {
        return "开始搜番...";
    }

    @Override
    protected String errorPrefix() {
        return "搜番异常：";
    }
}
