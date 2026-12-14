package com.haruhi.botserver.features.wordstrip.handler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.shared.constant.RegexEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.wordstrip.persistence.entity.WordStripSqlite;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.features.wordstrip.service.WordStripSqliteService;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.text.MessageFormat;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class WordStripShowHandler implements IGroupMessageHandler {
    @Override
    public int weight() {
        return HandlerWeightEnum.W_640.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_640.getName();
    }

    private final WordStripSqliteService wordStripService;

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onGroup(Bot bot, Message message) {
        MatchResult matchResult = CommandUtil.eq(message.getText(-1), "当前词条|本群词条|所有词条|查看所有词条|显示所有词条");
        if (!matchResult.isMatched()) {
            return false;
        }
        handle(bot, message);
        return true;
    }

    private void handle(Bot bot, Message message){
        LambdaQueryWrapper<WordStripSqlite> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(WordStripSqlite::getGroupId,message.getGroupId()).eq(WordStripSqlite::getSelfId,message.getSelfId());
        List<WordStripSqlite> list = wordStripService.list(queryWrapper);
        if(CollectionUtils.isEmpty(list)){
            bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText("本群没有词条"));
            return;
        }
        bot.sendGroupMessage(message.getGroupId(), processWordStrip(list),false);
    }

    private String processWordStrip(List<WordStripSqlite> list){
        StringBuilder stringBuilder = new StringBuilder("本群词条：\n");
        for (WordStripSqlite wordStrip : list) {
            stringBuilder.append(MessageFormat.format("[{0}]-[{1}] 创建人：{2}\n",wordStrip.getKeyWord(),wordStrip.getAnswer(),String.valueOf(wordStrip.getUserId())));
        }
        return stringBuilder.toString();
    }
}
