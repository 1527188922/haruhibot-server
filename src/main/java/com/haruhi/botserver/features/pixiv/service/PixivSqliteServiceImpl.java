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
import java.util.concurrent.ThreadLocalRandom;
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
            pixivs = roundByRandomWindow(num, isR18);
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
    /**
     * 随机窗口取图：先在 Java 里掷起点，再让 SQL 从该起点顺着主键取 num 条。
     * <p>
     * 随机性不交给数据库，是为了同一份 SQL 在 SQLite 和 MySQL 上都能跑——
     * SQLite 没有 {@code RAND()}（只有返回 64 位整数的 {@code RANDOM()}，
     * 与 MySQL 的 {@code RAND()} 返回值范围相反），写哪个函数都是方言。
     * 这里只用到 {@code MAX(id)} / {@code >=} / {@code ORDER BY} / {@code LIMIT}，属于公共子集。
     * <p>
     * 起点落在尾部、或尾部全被 is_r18 过滤掉时会不足 num 条甚至为空，
     * 此时从头再取一次，避免把"这批恰好没有"误报成"图库还没有图片"。
     */
    private List<PixivSqlite> roundByRandomWindow(int num, Boolean isR18) {
        Long maxId = pixivSqliteMapper.maxId();
        if (maxId == null || maxId <= 0) {
            return List.of();
        }
        // nextLong(bound) 取 [0, maxId)，避开 maxId+1 在 Long.MAX_VALUE 时的溢出
        long startId = ThreadLocalRandom.current().nextLong(maxId);
        List<PixivSqlite> pixivs = pixivSqliteMapper.roundByTagLimit(num, isR18, startId);
        if (CollectionUtils.isEmpty(pixivs) && startId > 0) {
            pixivs = pixivSqliteMapper.roundByTagLimit(num, isR18, 0);
        }
        return pixivs;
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
