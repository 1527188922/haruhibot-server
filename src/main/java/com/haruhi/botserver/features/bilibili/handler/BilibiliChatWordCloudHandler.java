package com.haruhi.botserver.features.bilibili.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.bilibili.client.model.bilibili.PlayerInfoResp;
import com.haruhi.botserver.features.bilibili.client.model.bilibili.BulletChatResp;
import com.haruhi.botserver.features.bilibili.service.BilibiliService;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.infrastructure.wordcloud.WordCloudScene;
import com.haruhi.botserver.infrastructure.wordcloud.WordSlicesTask;
import com.haruhi.botserver.shared.util.*;
import com.haruhi.botserver.infrastructure.wordcloud.WordCloudUtil;
import com.haruhi.botserver.bot.session.Bot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.io.File;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Component
@RequiredArgsConstructor
public class BilibiliChatWordCloudHandler implements IAllMessageHandler {

    /**
     * 拉弹幕 + 分词 + 画图是分钟级任务：超过这个时长还有人来抢，基本可以判定上一次卡住了
     */
    private static final Duration STUCK_WARN_AFTER = Duration.ofMinutes(30);

    @Override
    public int weight() {
        return HandlerWeightEnum.W_500.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_500.getName();
    }

    private final WebResourceConfig abstractPathConfig;
    private final BilibiliService bilibiliService;

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        String text = message.getText(-1);

        MatchResult<List<String>> matchResult = CommandUtil.matchCommand(text, CommandSpec.aliases("弹幕词云")
                .argCount(1));
        if (!matchResult.isMatched()) {
            return false;
        }
        String arg = matchResult.getArg(0);
        String bvid = bilibiliService.getBvidInText(arg);

        if (StringUtils.isBlank(bvid)) {
            log.warn("未获取到bvid:{}",arg);
            return false;
        }
        // 占位成功就派发到后台，onMessage 立刻返回；同一个会话对同一个视频同一时刻只生成一份。
        // 抢不到就回一句，不排队——刷弹幕词云是分钟级任务，排队等于让用户干等。
        KeyedGate.submit(LockKeys.bilibiliBulletWordCloud(bvid, message.isGroupMsg() ? message.getGroupId() : message.getUserId()),
                "弹幕词云-" + bvid,
                STUCK_WARN_AFTER,
                () -> bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                        MessageHolder.instanceText("弹幕词云正在生成中，莫着急...")),
                () -> handle(bot, message, bvid));
        return true;
    }

    private void handle(Bot bot, Message message, String bvid) {
        String outPutPath = null;
        try {

            PlayerInfoResp playerInfoResp = bilibiliService.getPlayerInfo(bvid);

            if(playerInfoResp == null || Objects.isNull(playerInfoResp.getCid())){
                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText("视频cid获取失败"));
                return;
            }
            BulletChatResp bulletChatResp = bilibiliService.getChatList(playerInfoResp.getCid());
            List<String> chatList = bulletChatResp != null ? bulletChatResp.getChatList() : null;
            if(chatList == null){
                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText("弹幕数为0，不生成"));
                return;
            }
            List<MessageHolder> textMessageHolders = MessageHolder.instanceText(MessageFormat.format("获取弹幕成功，数量：{0}\n视频标题：{1}\n开始生成...", String.valueOf(chatList.size()), playerInfoResp.getPart()));
            bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),textMessageHolders);

            List<String> list = WordSlicesTask.execute(chatList, WordCloudScene.BULLET);
            Map<String, Integer> map = WordCloudUtil.setFrequency(list);
            if(CollectionUtils.isEmpty(map)){
                List<MessageHolder> textMessageHolders1 = MessageHolder.instanceText("有效词料为0，不生成");
                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),textMessageHolders1);
                return;
            }
            String fileName = bvid + "-" + message.getUserId() + ".png";
            outPutPath = FileUtil.mkdirs(FileUtil.getBulletWordCloudDir()) + File.separator + fileName;
            File file = new File(outPutPath);
            FileUtil.deleteFile(file);
            WordCloudUtil.generateWordCloudImageV1(map,outPutPath);

            String url = Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT) ?
                    "file://"+file.getAbsolutePath()
                    : abstractPathConfig.webBulletWordCloudPath() + "/" + fileName + "?t=" + System.currentTimeMillis();
            log.info("弹幕词云地址：{}",url);

            MessageHolder imgMessageHolder = MessageHolder.instanceImage(url);
            bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(), Arrays.asList(imgMessageHolder));

        }catch (Exception e){
            List<MessageHolder> messageHolders = MessageHolder.instanceText(MessageFormat.format("弹幕词云生成异常:{0}",e.getMessage()));
            bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),messageHolders);
            DbLog.error(BusinessModuleEnum.BILIBILI,"弹幕词云异常",e);
        }
    }

}
