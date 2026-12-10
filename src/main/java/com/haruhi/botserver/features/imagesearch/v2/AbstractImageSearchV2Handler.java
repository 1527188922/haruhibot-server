package com.haruhi.botserver.features.imagesearch.v2;

import com.haruhi.botserver.bot.flow.ConcurrencyMode;
import com.haruhi.botserver.bot.flow.FailPolicy;
import com.haruhi.botserver.bot.flow.Flow;
import com.haruhi.botserver.bot.flow.FlowEngine;
import com.haruhi.botserver.bot.flow.FlowNode;
import com.haruhi.botserver.bot.flow.FlowOptions;
import com.haruhi.botserver.bot.flow.NodeContext;
import com.haruhi.botserver.bot.flow.NodeResult;
import com.haruhi.botserver.bot.flow.SessionScope;
import com.haruhi.botserver.bot.flow.UnmatchedPolicy;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProvider;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProviderFactory;
import com.haruhi.botserver.features.imagesearch.handler.ImageSearchProviderType;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageData;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 识图 v2：用 {@code bot.flow} 的节点流程重写"先发命令、再补图片"的两步交互。
 * <p>
 * 与旧版（{@code features.imagesearch.handler}）的区别只在状态怎么存：
 * 旧版用每个 handler 私有的 {@code ImageSearchTriggerResolver} + CacheSet 手写等待态，
 * 这里交给 {@link FlowEngine} 的会话——超时、隔离、key 拼装、续期规则都由引擎统一负责。
 * <p>
 * 流程只有两个节点：
 * <pre>
 * trigger（识别触发）─┬─ 回复的图 / 带图 / 只有命令……各分支自己收尾
 *                     └─ image（补充图片）── 只认"这一帧有没有图"，匹配上就开搜
 * </pre>
 * 等待态下用户再发一次命令，由 {@link UnmatchedPolicy#FALLBACK_ROOT} 回到 trigger 重新触发，
 * 行为和旧版一致（再回一次"图呢！"、重新计时）。
 *
 * @see Flow
 */
@Slf4j
public abstract class AbstractImageSearchV2Handler implements IAllMessageHandler {

    /**
     * 等图窗口：从命令发出那一刻算，30 秒内补图都算数。
     * 引擎只在命中节点时续期，用户期间聊别的不会把这个窗口拖长。
     */
    private static final long WAIT_IMAGE_SECONDS = 30L;
    /** 取被回复消息的超时：拿不到就当作没回复图片 */
    private static final long GET_REPLY_TIMEOUT_MILLIS = 2L * 1000L;

    private static final String NODE_TRIGGER = "trigger";
    private static final String NODE_IMAGE = "image";

    private final ImageSearchProviderFactory imageSearchProviderFactory;
    private final FlowEngine flowEngine;
    private final Flow<Void> flow;

    /**
     * @param flowId 流程唯一标识，会进会话 key；两个 handler 用它来隔离各自的等待态
     */
    protected AbstractImageSearchV2Handler(final FlowEngine flowEngine,
                                           final ImageSearchProviderFactory imageSearchProviderFactory,
                                           final String flowId) {
        this.flowEngine = flowEngine;
        this.imageSearchProviderFactory = imageSearchProviderFactory;
        this.flow = Flow.<Void>builder(flowId)
                .options(FlowOptions.defaults()
                        .ttl(WAIT_IMAGE_SECONDS, TimeUnit.SECONDS)
                        .scope(SessionScope.USER)
                        // 搜图是几十秒的同步任务，占着会话锁会让同一用户期间的消息全被判"忙"
                        .concurrency(ConcurrencyMode.NONE)
                        .unmatched(UnmatchedPolicy.FALLBACK_ROOT)
                        // 动作里已经回过"开始搜图"，异常时不能再让后面的 handler 重来一遍
                        .failPolicy(FailPolicy.CONSUMED))
                .root(FlowNode.<Void>node(NODE_TRIGGER)
                        .label("识别触发")
                        .action(this::onTrigger)
                        .child(FlowNode.<Void>node(NODE_IMAGE)
                                .label("补充图片")
                                .action(this::onImage)))
                .build();
    }

    @Override
    public boolean onMessage(final Bot bot, final Message message) {
        // allow 依赖配置，且为 false 时不该碰会话，所以留在流程外面
        if (!allow(bot, message)) {
            return false;
        }
        return flowEngine.handle(flow, bot, message).consumed();
    }

    protected boolean allow(final Bot bot, final Message message) {
        return true;
    }

    protected abstract String regex();

    protected ImageSearchProviderType providerType() {
        throw new UnsupportedOperationException("providerType must be supplied by single-provider handlers");
    }

    protected abstract String startSearchMessage();

    protected List<ImageSearchProvider> providers() {
        return List.of(imageSearchProviderFactory.getProvider(providerType()));
    }

    protected String waitingImageMessage() {
        return "图呢！";
    }

    protected String errorPrefix() {
        return "识图异常：";
    }

    /**
     * 入口节点：命令 + 回复的图 / 命令 + 本条消息的图 / 只有命令，三种情况在这里分流
     */
    private NodeResult onTrigger(final NodeContext<Void> ctx) {
        final Message message = ctx.message();
        final String regex = regex();

        // 1) 回复一张图并带上命令词：搜被回复的那张
        Message repliedImage = repliedImage(ctx.bot(), message, regex);
        if (repliedImage != null) {
            return search(ctx, repliedImage.getPicUrls().getFirst(), repliedImage);
        }

        // 2) 命令词 + 本条消息自带图：直接搜
        final List<MessageData> pics = message.getPicMessageData();
        final boolean command = isCommand(message, regex);
        if (command && CollectionUtils.isNotEmpty(pics)) {
            return search(ctx, pics.getFirst().getUrl(), null);
        }

        // 3) 只有命令词：提示补图，游标落在本节点，等下一条消息给图
        if (command) {
            ctx.reply(waitingImageMessage());
            return NodeResult.next();
        }

        return NodeResult.notMatched();
    }

    /**
     * 补图节点：走到这里说明上一条是命令、正在等图，这一帧只认"有没有图"，不再要求带命令词
     */
    private NodeResult onImage(final NodeContext<Void> ctx) {
        final List<MessageData> pics = ctx.message().getPicMessageData();
        if (CollectionUtils.isEmpty(pics)) {
            return NodeResult.notMatched();
        }
        return search(ctx, pics.getFirst().getUrl(), null);
    }

    /**
     * 跑一遍 provider 并收尾。
     * <p>
     * 先作废会话再开搜：搜索要几十秒，期间用户再发图不该再命中"等待图片"的会话，
     * 否则同一张图会被搜两遍（旧版是在搜索结束后才清缓存，有这个重复触发的窗口）。
     */
    private NodeResult search(final NodeContext<Void> ctx, final String imageUrl, final Message repliedImage) {
        ctx.clearSession();

        final String tip = startSearchMessage();
        if (StringUtils.isNotBlank(tip)) {
            ctx.reply(tip);
        }

        for (ImageSearchProvider provider : providers()) {
            try {
                provider.search(ctx.bot(), ctx.message(), repliedImage, imageUrl);
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.IMAGE_SEARCH, "{}{} provider:{}",
                        errorPrefix(), imageUrl, provider.type(), e);
                ctx.reply(provider.type() + " " + errorPrefix() + e.getMessage());
            }
        }
        return NodeResult.end();
    }

    /**
     * 被回复的消息是不是一张图，且本条消息是"命令词回复它"
     */
    private Message repliedImage(final Bot bot, final Message message, final String regex) {
        if (!message.isReplyMsg() || !message.isTextMsg()) {
            return null;
        }
        final String text = message.getText(0);
        if (text == null || !text.trim().matches(regex)) {
            return null;
        }
        final List<String> replyMsgIds = message.getReplyMsgIds();
        if (CollectionUtils.isEmpty(replyMsgIds)) {
            return null;
        }
        SyncResponse<Message> response = bot.getMsg(replyMsgIds.getFirst(), GET_REPLY_TIMEOUT_MILLIS);
        Message replied = response == null ? null : response.getData();
        if (replied != null && replied.isPicMsg() && CollectionUtils.isNotEmpty(replied.getPicUrls())) {
            return replied;
        }
        return null;
    }

    /**
     * 文本是否精确命中命令词（正则按 {@code |} 拆开后逐个全等比较）
     */
    private boolean isCommand(final Message message, final String regex) {
        final List<String> texts = message.getTexts();
        if (CollectionUtils.isEmpty(texts)) {
            return false;
        }
        final String text = texts.getFirst().trim();
        for (String item : regex.split("\\|")) {
            if (item.equals(text)) {
                return true;
            }
        }
        return false;
    }
}
