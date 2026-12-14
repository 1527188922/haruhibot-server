package com.haruhi.botserver.features.torrent.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import cn.hutool.core.text.StrFormatter;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.torrent.client.model.btbtla.SearchResult;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.torrent.service.BtbtlaService;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;


@Slf4j
@Component
@RequiredArgsConstructor
public class BtbtlaHandler implements IAllMessageHandler {


    private final BtbtlaService btbtlaService;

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
        MatchResult<String> matchResult = CommandUtil.matchText(message.getText(-1), CommandSpec.aliases("bt")
                .restAsText()
                .argCount(1));
        if (!matchResult.isMatched()) {
            return false;
        }
        handle(bot, message, matchResult.getData());
        return true;
    }

    private void handle(Bot bot, Message message, String keyword){
        SearchResult searchResult = btbtlaService.search(keyword);
        if (searchResult.getException() != null) {
            log.error("bt影视搜索异常 {}",keyword,searchResult.getException());
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), MessageHolder.instanceText(
                    StrFormatter.format("搜索【{}】异常\n{}",keyword,searchResult.getException().getMessage())
            ));
            return;
        }
        List<SearchResult.ModuleItem> moduleItems = searchResult.getModuleItems();
        if (CollectionUtils.isEmpty(moduleItems)) {
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), MessageHolder.instanceText(
                    StrFormatter.format("无搜索结果【{}】",keyword)
            ));
            return;
        }
        List<ForwardMsgItem> forwardMsgItems = new ArrayList<>();
        forwardMsgItems.add(ForwardMsgItem.instance(bot.getId(),bot.getBotName(),
                MessageHolder.instanceText(StrFormatter.format("搜索【{}】完成", keyword))));
        forwardMsgItems.addAll(resultToForwardMsgItemList(bot, moduleItems));
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardMsgItems);
    }

    private List<ForwardMsgItem> resultToForwardMsgItemList(Bot bot, List<SearchResult.ModuleItem> moduleItems) {
        return moduleItems.stream().map(item->{
            List<MessageHolder> messageHolders = MessageHolder.instanceText(StrFormatter.format(
                    "{}\n{}\n{}\n{}",
                    item.getTitle(),
                    Stream.of(item.getYear(),item.getCountry(),item.getCategory()).filter(StringUtils::isNotBlank).collect(Collectors.joining(" | ")),
                    "简介："+item.getDescription(),
                    "磁力下载："+btbtlaService.getDomain()+item.getDetailHref()

            ));
            messageHolders.add(0, MessageHolder.instanceImage(item.getItemPicUrl()));
            return ForwardMsgItem.instance(bot.getId(), bot.getBotName(), messageHolders);
        }).collect(Collectors.toList());
    }

}
