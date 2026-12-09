package com.haruhi.botserver.features.pixiv.service;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.pixiv.persistence.entity.PixivSqlite;
import com.haruhi.botserver.features.pixiv.persistence.mapper.PixivSqliteMapper;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.shared.util.CommonUtil;
import com.haruhi.botserver.shared.util.LockKeys;
import com.haruhi.botserver.bot.session.Bot;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class PixivSqliteServiceImpl extends ServiceImpl<PixivSqliteMapper, PixivSqlite> implements PixivSqliteService {

    @Autowired
    private PixivSqliteMapper pixivSqliteMapper;

    @Override
    public void roundSend(Bot bot, int num, Boolean isR18, List<String> tags, Message message) {
        // 一个群/私聊同时只发一轮：每轮几十张图，重复触发纯属浪费；抢不到立刻回一句，不排队
        KeyedGate.run(LockKeys.pixivRoundSend(message.getSelfId(), message.getGroupId(), message.getUserId()),
                "pixiv轮播-" + message.getUserId(),
                () -> bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText("上一轮图片还在发送中，请稍后再试")),
                () -> doRoundSend(bot, num, isR18, tags, message));
    }

    private void doRoundSend(Bot bot, int num, Boolean isR18, List<String> tags, Message message) {
        List<PixivSqlite> pixivs = null;
        HashSet<PixivSqlite> pixivHashSet = null;
        boolean tagEmpty = CollectionUtils.isEmpty(tags);
        if (tagEmpty) {
            pixivs = pixivSqliteMapper.roundByTagLimit(num, isR18, null);
        } else {
            pixivs = pixivSqliteMapper.roundByTagsAll(isR18, tags);

        }
        if (CollectionUtils.isEmpty(pixivs)) {
            empty(bot, tagEmpty, message, tags);
            return;
        }
        int size = pixivs.size();
        if(size > num){
            pixivHashSet = new HashSet<>(num);
            while (pixivHashSet.size() < num){
                pixivHashSet.add(pixivs.get(CommonUtil.randomInt(0,size - 1)));
            }
        }else if(size == num || size > 0){
            pixivHashSet = new HashSet<>(pixivs);
        }
        List<String> messages = null;
        if(!pixivHashSet.isEmpty()){
            messages = pixFormat(pixivHashSet);
        }else{
            messages = pixFormat(pixivs);
        }
        if (!CollectionUtils.isEmpty(messages)) {

            List<ForwardMsgItem> forwardMsgItems = messages.stream()
                    .map(e -> ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(), MessageHolder.instanceText(e)))
                    .collect(Collectors.toList());

            bot.sendForwardMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),forwardMsgItems);
        }
    }
    private void empty(Bot bot,boolean noTag, Message message, List<String> tags){
        if(noTag){
            bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                    MessageHolder.instanceText("pix图库还没有图片~"));
        }else{
            bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),
                    MessageHolder.instanceText(MessageFormat.format("没有[{0}]的图片，换一个tag试试吧~", String.join("/", tags))));
        }
    }
    private List<String> pixFormat(Collection<PixivSqlite> pixivs){
        List<String> strings = new ArrayList<>(pixivs.size());

        for (PixivSqlite pixiv : pixivs) {
            strings.add(MessageFormat.format(
                    "标题：{0}\n作者：{1}\nuid：{2}\npid：{3}\nr18：{4}\n1原图：{5}\n2原图：{6}",
                    pixiv.getTitle(),
                    pixiv.getAuthor(),
                    pixiv.getUid(),
                    pixiv.getPid(),
                    pixiv.getIsR18() == 1 ? "是" : "否", pixiv.getImgUrl(),
                    MessageFormat.format("https://pixiv.re/{0}-1.jpg",pixiv.getPid())
            ));
        }
        return strings;
    }

}
