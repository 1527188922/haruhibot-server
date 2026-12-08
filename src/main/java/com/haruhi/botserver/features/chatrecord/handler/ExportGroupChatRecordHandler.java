package com.haruhi.botserver.features.chatrecord.handler;

import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.configuration.metadata.ConfigKey;

import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.shared.annotation.SuperuserAuthentication;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.shared.model.BaseResp;
import com.haruhi.botserver.integration.onebot.model.DownloadFileResp;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.features.chatrecord.service.ChatRecordService;
import com.haruhi.botserver.shared.util.ArgSpec;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang.text.StrBuilder;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
public class ExportGroupChatRecordHandler implements IGroupMessageHandler {

    @Override
    public int weight() {
        return HandlerWeightEnum.W_230.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_230.getName();
    }
    
    @Autowired
    private ChatRecordService chatRecordService;
    @Autowired
    private WebResourceConfig webResourceConfig;
    
    private final static ConcurrentMap<String, AtomicBoolean> LOCK_MAP = new ConcurrentHashMap<>();

    /**
     * 命令规格提出来做成常量：onGroup 在群消息链上，每条消息都会进来，
     * 内联写法会导致每条消息都重新 split 别名、排序、编译分隔正则。
     */
    private static final CommandSpec CMD = CommandSpec.aliases(
                    "导出聊天|导出聊天记录|导出聊天记录excel|导出聊天excel|生成聊天excel")
            .argCountAny(0, 1)
            .arg(0, ArgSpec.numeric().label("群号"))
            .usage("导出聊天 [群号]，不填则导出本群");


    @SuperuserAuthentication
    @Override
    public boolean onGroup(Bot bot, Message message) {
        if(!message.isTextOrAtBotMsg()){
            return false;
        }
        MatchResult<List<String>> matchResult = CommandUtil.matchCommand(message.getText(-1), CMD);
        if (!matchResult.isMatched()) {
            // 是这条命令但参数不对（如"导出聊天 abc"）：回提示并消费掉，否则用户以为机器人没反应
            if (StringUtils.isNotBlank(matchResult.getMsg())) {
                bot.sendGroupMessage(message.getGroupId(), MessageHolder.instanceText(matchResult.getMsg()));
                return true;
            }
            return false;
        }

        Long targetGroupId = matchResult.getArg(Long.class, 0, message.getGroupId());

        AtomicBoolean lock = LOCK_MAP.get(String.valueOf(targetGroupId));
        if (lock == null) {
            AtomicBoolean newLock = new AtomicBoolean(false);
            LOCK_MAP.put(String.valueOf(targetGroupId), newLock);
            exportExcel(bot, message, targetGroupId, newLock);
            return true;
        }
        if (!lock.compareAndSet(false, true)) {
            bot.sendGroupMessage(message.getGroupId(), MessageHolder.instanceText("正在生成Excel中，请稍等..."));
            return true;
        }
        exportExcel(bot, message, targetGroupId, lock);
        return true;
    }

    /**
     * @param targetGroupId 要导出的群，来自参数；没带参数时是当前群
     */
    private void exportExcel(Bot bot, Message message, long targetGroupId, AtomicBoolean lock){
        Long currentGroupId = message.getGroupId();
        boolean sameGroup = currentGroupId != null && currentGroupId == targetGroupId;
        // 结果统一回到发命令的群：跨群导出时把 Excel 传到目标群会打扰那边的人
        bot.sendGroupMessage(currentGroupId, MessageHolder.instanceText(
                sameGroup ? "开始生成Excel文件..." : "开始生成群 " + targetGroupId + " 的Excel文件..."));
        try {
            // @ 列表只能取自当前这条消息：跨群导出时按这些 QQ 过滤目标群的记录（QQ 号全局唯一）
            List<String> atQQs = message.getAtQQs();
            BaseResp<File> baseResp = chatRecordService.exportGroupChatRecord(targetGroupId, atQQs);
            if (!BaseResp.SUCCESS_CODE.equals(baseResp.getCode())) {
                bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText(baseResp.getMsg()));
                return;
            }
            File excelFile = baseResp.getData();
            String fileName = excelFile.getName();
            String url = webResourceConfig.webExcelPath() + "/" + fileName;
            StrBuilder strBuilder = new StrBuilder();
            strBuilder.append("生成完成，正在上传群文件").append("\n");
            strBuilder.append("浏览器打开下方链接可下载Excel");

            List<ForwardMsgItem> forwardMsgs = new ArrayList<>();
            forwardMsgs.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(), MessageHolder.instanceText(strBuilder.toString())));
            forwardMsgs.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(), MessageHolder.instanceText(url)));

            bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardMsgs);

            String filePath = "";
            if (Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)) {
                filePath = excelFile.getAbsolutePath();
            }else{
                long l6 = System.currentTimeMillis();
                SyncResponse<DownloadFileResp> downloadFileRes = bot.downloadFile(url, 1, null, -1);
                log.info("qq客户端下载群聊excel文件完成 cost:{} resp:{}",(System.currentTimeMillis()-l6),JSONObject.toJSONString(downloadFileRes));
                if (downloadFileRes == null || downloadFileRes.getData() == null || StringUtils.isBlank(downloadFileRes.getData().getFile())) {
                    return;
                }
                filePath = downloadFileRes.getData().getFile();
            }
            long l5 = System.currentTimeMillis();
            log.info("开始上传qq文件：{}",filePath);
            bot.uploadGroupFile(message.getGroupId(), filePath, fileName, null, Duration.ofMinutes(10).toMillis(), syncResponse -> {
                // 如果是串行上传模式：cost = 排队时长 + 上传耗时
                log.info("群聊记录excel上传完成 cost:{} resp:{}",(System.currentTimeMillis()-l5),JSONObject.toJSONString(syncResponse));
            });
        }catch (Exception e){
            log.error("导出群聊记录异常", e);
            String err = "导出群聊记录异常\n"+ "群号："+ targetGroupId + "\n"+e.getMessage();
            bot.sendGroupMessage(message.getGroupId(),
                    MessageHolder.instanceText(err));
        }finally {
            lock.set(false);
        }
    }

}
