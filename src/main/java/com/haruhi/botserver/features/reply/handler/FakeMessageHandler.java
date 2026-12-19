package com.haruhi.botserver.features.reply.handler;

import com.haruhi.botserver.bot.handler.IGroupMessageHandler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.GroupMember;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.RandomUtil;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@Component
@Slf4j
public class FakeMessageHandler implements IGroupMessageHandler {
    

    @Override
    public int weight() {
        return HandlerWeightEnum.W_430.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_430.getName();
    }

    private static final String CMD_PREFIX = "朋友说|我朋友说|我朋友都说|朋友都说|朋友说过|我朋友说过|我朋友老说|我朋友总说|我朋友老是说|我朋友总是说|我朋友他说|我朋友她说|我朋友它说|朋友他说|朋友她说|朋友它说";

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onGroup(Bot bot, Message message) {
        // 只接受 text + at 机器人；命令文本取自 text 段，不能用 rawMessage——
        // rawMessage 是 CQ 码串，@机器人后是 "[CQ:at,qq=x] 朋友说 xxx"，前缀匹配必然失效

        MatchResult<String> matchResult = CommandUtil.matchText(message.getText(-1), CommandSpec.aliases(CMD_PREFIX)
                .restAsText()
                .argCount(1));
        if(!matchResult.isMatched()){
            return false;
        }
        handle(bot, message, matchResult.getData());
        return true;
    }

    private void handle(Bot bot, Message message, String word){
        word = word.replaceFirst("他|她|它","我");
        try {
            SyncResponse<List<GroupMember>> syncResponse = bot.getGroupMemberList(message.getGroupId(), Duration.ofSeconds(10).toMillis());

            List<GroupMember> groupMemberList = syncResponse.getData();
            if(!CollectionUtils.isEmpty(groupMemberList)){
                List<Long> longs = Arrays.asList(message.getSelfId(), message.getUserId());
                groupMemberList.removeIf(next -> longs.contains(next.getUserId()));
            }
            if(CollectionUtils.isEmpty(groupMemberList)){
//                    Server.sendGroupMessage(session,message.getGroupId(),"你哪来的朋友？",true);
                return;
            }
            int i = RandomUtil.randomInt(0, groupMemberList.size() - 1);
            GroupMember friend = groupMemberList.get(i);

            ForwardMsgItem instance = ForwardMsgItem.instance(friend.getUserId(), friend.getNickname(), MessageHolder.instanceText(word));
            bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), Collections.singletonList(instance));
        }catch (Exception e){
            log.error("发送假消息异常",e);
        }
    }
}
