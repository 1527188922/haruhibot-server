package com.haruhi.botserver.features.chatrecord.handler;

import com.haruhi.botserver.bot.handler.IGroupMessageHandler;


import cn.hutool.core.date.DateTime;
import cn.hutool.core.date.DateUtil;
import com.github.pagehelper.PageInfo;
import com.haruhi.botserver.integration.onebot.model.CqCodeTypeEnum;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.chatrecord.model.ChatRecordVo;
import com.haruhi.botserver.features.chatrecord.service.ChatRecordService;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.features.chatrecord.model.ChatRecordQueryReq;
import com.haruhi.botserver.bot.session.Bot;
import com.simplerobot.modules.utils.KQCodeUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;

@Component
public class WhoTaggedMeHandler  implements IGroupMessageHandler {
    // 查询近24小时是否有人at
    public static final int OFFSET_HOURS = -48;


    @Autowired
    private ChatRecordService chatRecordService;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_530.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_530.getName();
    }


    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        String text = message.getText(0);
        return StringUtils.isNotBlank(text)
                && ("谁at我".equalsIgnoreCase(text.trim()) || "谁@我".equalsIgnoreCase(text.trim()));
    }

    @Override
    public boolean onGroup(Bot bot, Message message) {
        ChatRecordQueryReq chatRecordQueryReq = new ChatRecordQueryReq();
        chatRecordQueryReq.setMessageType(message.getMessageType());
        chatRecordQueryReq.setGroupId(message.getGroupId());
        chatRecordQueryReq.setStartTime(
                DateUtil.format(
                        DateUtil.offsetHour(new DateTime(), OFFSET_HOURS),
                        DateTimeUtil.PatternEnum.yyyyMMddHHmmss.getPattern()
                )
        );
        chatRecordQueryReq.setPageSize(1);
        chatRecordQueryReq.setContent(KQCodeUtils.INSTANCE.toCq(
                CqCodeTypeEnum.at.getType(),
                new HashMap<>(1){{
                    put("qq", message.getUserId());
                }}
        ));
        PageInfo<ChatRecordVo> pageInfo = chatRecordService.search(chatRecordQueryReq, true, false);

        List<ChatRecordVo> list = pageInfo.getList();
        if (list.isEmpty()) {
            bot.sendGroupMessage(message.getGroupId(), MessageHolder.instanceText("最近好像没人at你。。"));
            return true;
        }
        ChatRecordVo first = list.getFirst();

        List<MessageHolder> messageHolders = MessageHolder.instanceReply(first.getMessageId());
        messageHolders.addAll(MessageHolder.instanceText("这里有人at你"));
        bot.sendGroupMessage(message.getGroupId(), messageHolders);
        return true;
    }
}
