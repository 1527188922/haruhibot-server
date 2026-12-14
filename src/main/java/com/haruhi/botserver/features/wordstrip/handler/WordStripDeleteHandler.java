package com.haruhi.botserver.features.wordstrip.handler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.wordstrip.persistence.entity.WordStripSqlite;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.features.wordstrip.service.WordStripSqliteService;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.text.MessageFormat;

@Slf4j
@Component
@RequiredArgsConstructor
public class WordStripDeleteHandler implements IGroupMessageHandler {
    @Override
    public int weight() {
        return HandlerWeightEnum.W_660.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_660.getName();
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
        // 文本取自 text 段，不能用 rawMessage：@机器人后 rawMessage 带 "[CQ:at,qq=x]" 前缀，命令匹配不到

        MatchResult<String> matchResult = CommandUtil.matchText(message.getText(-1), CommandSpec.aliases("/删除词条|删除词条")
                .restAsText()
                .argCount(1));
        if (!matchResult.isMatched()) {
            return false;
        }
        handle(bot, message, matchResult.getData());
        return true;
    }

    private void handle(Bot bot, Message message, String finalKeyWord){
        LambdaQueryWrapper<WordStripSqlite> queryWrapper = new LambdaQueryWrapper<>();
        queryWrapper.eq(WordStripSqlite::getGroupId,message.getGroupId())
                .eq(WordStripSqlite::getSelfId,message.getSelfId())
                .eq(WordStripSqlite::getKeyWord, finalKeyWord);
        WordStripSqlite one = wordStripService.getOne(queryWrapper);
        if(one == null){
            bot.sendGroupMessage(message.getGroupId(),MessageFormat.format("词条不存在：{0}",finalKeyWord),false);
            return;
        }
        if(!one.getUserId().equals(message.getUserId())){
            bot.sendGroupMessage(message.getGroupId(),
                    MessageFormat.format("你不是该词条的创建人，不可删除：{0}\n创建人:{1}",finalKeyWord,String.valueOf(one.getUserId())),false);
            return;
        }
        try {
            if (wordStripService.removeById(one.getId())) {
                WordStripHandler.removeCache(message.getSelfId(),message.getGroupId(),finalKeyWord);
                bot.sendGroupMessage(message.getGroupId(),MessageFormat.format("删除词条成功：{0}",finalKeyWord),false);
            }
        }catch (Exception e){
            bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText(MessageFormat.format("删除词条异常：{0}",e.getMessage())));
            log.error("删除词条异常",e);
        }
    }
}
