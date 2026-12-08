package com.haruhi.botserver.features.ai.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Role;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.util.LockKeys;
import com.haruhi.botserver.shared.util.MatchResult;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class QianWenHandler implements IAllMessageHandler {

    private static final ConcurrentHashMap<String, QianWen> CACHE = new ConcurrentHashMap<>();
    private static final String MODEL = "qwen1.5-72b-chat";

    /**
     * 单轮模型调用正常几十秒；超过这个时长还有人来抢，基本可以判定上一次卡在 HTTP 上了
     */
    private static final Duration STUCK_WARN_AFTER = Duration.ofMinutes(3);

    /**
     * 会话标识：同一个字符串既做 {@link #CACHE} 的 key，也做 {@link KeyedGate} 的 key。
     * <p>
     * 原来这里是 {@code selfId + groupId} 无分隔拼接，{@code selfId=1,group=23} 与 {@code selfId=12,group=3}
     * 会拼成同一个字符串，两个不同的群共用一段对话历史；也没有区分群聊与私聊。
     */
    private String key(Message message) {
        return LockKeys.aiQianwen(message.getSelfId(), message.getGroupId(), message.getUserId());
    }


    @Override
    public String funName() {
        return HandlerWeightEnum.W_880.getName();
    }
    
    @Override
    public int weight() {
        return HandlerWeightEnum.W_880.getWeight();
    }
    
    
    @Override
    public boolean onMessage(Bot bot, Message message) {
        MatchResult<String> match = matches(message);
        if(!match.isMatched()){
            return false;
        }

        String data = match.getData();
        String key = key(message);
        // computeIfAbsent：原来的 get → new → put 不是原子的，两帧并发会各造一个会话对象，
        // history 各存一份（对话直接断片），而且两个对象各持一把锁，互斥形同不存在
        QianWen qianWen = CACHE.computeIfAbsent(key, ignored -> new QianWen(MODEL));

        String res;
        // 占位失败立刻回一句，不排队：千问一轮就是几十秒，后来者等到的必然是"上一轮的结果"
        KeyedGate.Handle gate = KeyedGate.tryEnter(key,
                "千问会话-" + message.getUserId(),
                STUCK_WARN_AFTER);
        if (gate == null) {
            res = "上一任务还未结束，请稍等。。。";
        } else {
            try (gate) {
                res = qianWen.call(data);
            }
        }
        bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText(res));
        return true;
    }
    private MatchResult<String> matches(Message message){
        if(!message.isTextMsg()){
            return MatchResult.unmatched();
        }
        String prefix = "qw ";
        String text = message.getText(0);
        if(!text.startsWith(prefix)){
            return MatchResult.unmatched();
        }
        String msg = text.replaceFirst(prefix,"");
        if(StringUtils.isBlank(msg)){
            return MatchResult.unmatched();
        }
        return MatchResult.matched(msg);
    }
    
    
    public static class QianWen{
        private final String model;
        private final List<com.alibaba.dashscope.common.Message> history;
        private final Generation gen;
        
        public QianWen(String model){
            this.model = model;
            history = new ArrayList<>();
            gen = new Generation();
        }
        
        public void clear(){
            history.clear();
        }
        
        /**
         * 调用方必须已经通过 {@link KeyedGate} 占住该会话的 key：
         * 互斥由外层门禁负责，这里只管 history 与模型调用（history 是普通 ArrayList，不自己加锁）
         */
        public String call(String msg){
            try {
                history.add(createMessage(Role.USER,msg));
                GenerationParam generationParam = createGenerationParam(history);
                GenerationResult call = gen.call(generationParam);
                com.alibaba.dashscope.common.Message message = call.getOutput().getChoices().getFirst().getMessage();
                String content = message.getContent();
                history.add(message);
                return content;
            }catch (Exception e){
                history.remove(history.size() - 1);
                log.error("请求千问异常",e);
                return "异常：" + e.getMessage();
            }
            
        }

        private GenerationParam createGenerationParam(List<com.alibaba.dashscope.common.Message> messages) {

            String apiKey = Configs.getStr(ConfigKey.QIANWEN_API_KEY, null);

            return GenerationParam.builder()
                    .model(model)
                    .messages(messages)
                    .apiKey(apiKey)
                    .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                    .topP(0.8)
                    .build();
        }
        private com.alibaba.dashscope.common.Message createMessage(Role role, String content) {
            return com.alibaba.dashscope.common.Message.builder().role(role.getValue()).content(content).build();
        }
        
    }

   
}
