package com.haruhi.botserver.features.torrent.handler;

import cn.hutool.core.text.StrFormatter;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.torrent.model.TorrentItem;
import com.haruhi.botserver.features.torrent.model.TorrentSearchResult;
import com.haruhi.botserver.features.torrent.model.TorrentSort;
import com.haruhi.botserver.features.torrent.provider.TorrentSearchProvider;
import com.haruhi.botserver.features.torrent.provider.TorrentSearchProviderFactory;
import com.haruhi.botserver.infrastructure.concurrent.ThreadPoolUtil;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.util.ArgSpec;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * bt搜索，支持从多个站点同时搜索
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BtSearchHandler implements IAllMessageHandler {

    private static final CommandSpec CMD = CommandSpec.aliases("bt")
            .argCountAny(1, 2, 3)
            .arg(0, ArgSpec.any().label("关键词"))
            .arg(1, ArgSpec.oneOf(TorrentSort.labels()).label("排序方式"))
            .arg(2, ArgSpec.numeric(1, 9).label("页码").custom(v -> Integer.parseInt(v) >= 1, "必须大于0"))
            .usage("bt关键词 [时间|大小|相关度|热门] [页码]");

    private final TorrentSearchProviderFactory providerFactory;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_460.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_460.getName();
    }

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        if (!message.isTextOrAtBotMsg()) {
            return false;
        }
        // bt 功能默认只在私聊可用，群聊要显式开启
        boolean allowGroup = Configs.getBool(ConfigKey.BOT_SWITCH_SEARCH_BT_ALLOW_GROUP, false);
        return !message.isGroupMsg() || allowGroup;
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        MatchResult<List<String>> matchResult = CommandUtil.matchCommand(message.getText(-1), CMD);
        if (!matchResult.isMatched()) {
            // 是这条命令但参数不对时回提示，避免用户以为机器人没反应
            if (StringUtils.isNotBlank(matchResult.getMsg())) {
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText(matchResult.getMsg()));
                return true;
            }
            return false;
        }
        String keyword = matchResult.getArg(0);
        TorrentSort sort = TorrentSort.fromLabel(matchResult.getArg(1));
        int page = matchResult.getArg(Integer.class, 2, 1);
        ThreadPoolUtil.getHandleCommandPool().execute(() -> handle(bot, message, keyword, sort, page));
        return true;
    }

    private void handle(Bot bot, Message message, String keyword, TorrentSort sort, int page) {
        List<String> errorMessages = new ArrayList<>();
        Integer totalPages = null;
        int resultCount = 0;
        for (TorrentSearchProvider provider : providerFactory.getProviders()) {
            TorrentSort effectiveSort = sort != null ? sort : provider.defaultSort();
            TorrentSearchResult searchResult = provider.search(keyword, effectiveSort, page);
            if (searchResult.getException() != null) {
                log.error("bt搜索异常 provider:{} keyword:{}", provider.name(), keyword, searchResult.getException());
                errorMessages.add(provider.name() + "：" + searchResult.getException().getMessage());
                continue;
            }
            if (searchResult.getTotalPages() != null) {
                totalPages = totalPages == null
                        ? searchResult.getTotalPages()
                        : Math.max(totalPages, searchResult.getTotalPages());
            }
            List<TorrentItem> items = searchResult.getItems();
            if (items == null || items.isEmpty()) {
                continue;
            }
            List<ForwardMsgItem> providerMsgItems = new ArrayList<>(items.size() + 1);
            providerMsgItems.add(ForwardMsgItem.instance(bot.getId(), bot.getBotName(),
                    MessageHolder.instanceText(buildHeader(keyword, provider.name(), effectiveSort,
                            page, searchResult.getTotalPages()))));
            for (TorrentItem item : items) {
                providerMsgItems.add(ForwardMsgItem.instance(bot.getId(), bot.getBotName(),
                        buildItemHolders(item)));
                resultCount++;
            }
            bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    providerMsgItems);
        }
        if (resultCount == 0) {
            if (!errorMessages.isEmpty()) {
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText(StrFormatter.format("搜索【{}】异常\n{}",
                                keyword, String.join("\n", errorMessages))));
            } else {
                StringBuilder noResult = new StringBuilder(StrFormatter.format("无搜索结果【{}】", keyword));
                if (totalPages != null) {
                    noResult.append("\n页码：").append(page).append("/").append(totalPages);
                }
                bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText(noResult.toString()));
            }
            return;
        }
        if (!errorMessages.isEmpty()) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    MessageHolder.instanceText(StrFormatter.format("搜索【{}】部分站点异常\n{}",
                            keyword, String.join("\n", errorMessages))));
        }
    }

    private String buildHeader(String keyword, String providerName, TorrentSort sort, int page, Integer totalPages) {
        StringBuilder header = new StringBuilder(StrFormatter.format("搜索【{}】完成", keyword));
        header.append("\n搜索站点：").append(providerName);
        if (sort != null) {
            header.append("\n排序方式：").append(sort.getLabel());
        }
        if (totalPages != null) {
            header.append("\n页码：").append(page).append("/").append(totalPages);
        } else if (page > 1) {
            header.append("\n页码：").append(page);
        }
        return header.toString();
    }

    private List<MessageHolder> buildItemHolders(TorrentItem item) {
        StringBuilder text = new StringBuilder(StringUtils.defaultString(item.getTitle()));
        if (StringUtils.isNotBlank(item.getDescription())) {
            text.append("\n").append(item.getDescription());
        }
        if (StringUtils.isNotBlank(item.getMagnetUrl())) {
            text.append("\n").append(item.getMagnetUrl());
        } else if (StringUtils.isNotBlank(item.getDetailUrl())) {
            text.append("\n磁力下载：").append(item.getDetailUrl());
        }
        List<MessageHolder> messageHolders = MessageHolder.instanceText(text.toString());
        if (StringUtils.isNotBlank(item.getCoverUrl())) {
            messageHolders.add(0, MessageHolder.instanceImage(item.getCoverUrl()));
        }
        return messageHolders;
    }
}
