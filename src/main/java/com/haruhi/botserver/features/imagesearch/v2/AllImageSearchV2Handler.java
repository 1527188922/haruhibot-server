package com.haruhi.botserver.features.imagesearch.v2;

import com.haruhi.botserver.bot.flow.FlowEngine;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProvider;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProviderFactory;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.shared.constant.RegexEnum;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 聚合识图 v2（流程版）。
 * <p>
 * <b>启用前请注释掉旧的 {@code AllImageSearchHandler} 上的 {@code @Component}。</b>
 * 两者权重相同，同时注册会触发 {@code MessageDispatcher} 的 "Duplicate weight appear" 直接启动失败——
 * 这也正好是"只能启用一套"的强制约束。
 */
//@Component
public class AllImageSearchV2Handler extends AbstractImageSearchV2Handler {

    private final ImageSearchProviderFactory imageSearchProviderFactory;

    public AllImageSearchV2Handler(final FlowEngine flowEngine,
                                   final ImageSearchProviderFactory imageSearchProviderFactory) {
        super(flowEngine, imageSearchProviderFactory, "imagesearch-all");
        this.imageSearchProviderFactory = imageSearchProviderFactory;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_770.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_770.getName();
    }

    @Override
    protected boolean allow(final Bot bot, final Message message) {
        boolean searchImageAllowGroup = Configs.getBool(ConfigKey.BOT_SWITCH_SEARCH_IMAGE_ALLOW_GROUP, false);
        return searchImageAllowGroup || !message.isGroupMsg();
    }

    @Override
    protected String regex() {
        return RegexEnum.SEARCH_IMAGE.getValue();
    }

    @Override
    protected List<ImageSearchProvider> providers() {
        return imageSearchProviderFactory.getAllProviders();
    }

    @Override
    protected String startSearchMessage() {
        return "开始聚合识图...";
    }
}
