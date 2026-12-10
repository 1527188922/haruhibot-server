package com.haruhi.botserver.features.imagesearch.v2;

import com.haruhi.botserver.bot.flow.FlowEngine;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProviderFactory;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProviderType;
import com.haruhi.botserver.shared.constant.RegexEnum;
import org.springframework.stereotype.Component;

/**
 * SauceNao 识图 v2（流程版）。
 * <p>
 * <b>启用前请注释掉旧的 {@code SauceNaoSearchImageHandler} 上的 {@code @Component}。</b>
 * 权重相同，同时注册会启动失败。
 */
//@Component
public class SauceNaoSearchImageV2Handler extends AbstractImageSearchV2Handler {

    public SauceNaoSearchImageV2Handler(final FlowEngine flowEngine,
                                        final ImageSearchProviderFactory imageSearchProviderFactory) {
        // flowId 与聚合识图区分开：两者共用同一组命令词，会话必须各自独立，否则会互相顶掉等待态
        super(flowEngine, imageSearchProviderFactory, "imagesearch-saucenao");
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_760.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_760.getName();
    }

    @Override
    protected String regex() {
        return RegexEnum.SEARCH_IMAGE.getValue();
    }

    @Override
    protected ImageSearchProviderType providerType() {
        return ImageSearchProviderType.SAUCENAO;
    }

    @Override
    protected String startSearchMessage() {
        return "开始搜图...";
    }
}
