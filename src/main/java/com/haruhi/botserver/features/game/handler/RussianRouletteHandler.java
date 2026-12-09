package com.haruhi.botserver.features.game.handler;

import com.haruhi.botserver.infrastructure.cache.CacheMap;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.bot.handler.IGroupMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * 俄罗斯轮盘
 * 过期时间一分钟 每个操作执行后刷新过期时间
 */
@Component
@Slf4j
public class RussianRouletteHandler implements IGroupMessageHandler {
    @Override
    public int weight() {
        return HandlerWeightEnum.W_370.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_370.getName();
    }

    private static final int maxPlayers = 2;
    private static final int maxBullets = 6; //子弹下标 0-5

    private final CacheMap<String,RussianRouletteGame> cache = new CacheMap<>(10, TimeUnit.MINUTES,999);
    private String cacheKey(Message message){
        return message.getGroupId() + "-" + message.getSelfId();
    }
    
    
    @Override
    public boolean onGroup(Bot bot, Message message) {
        // 对发起游戏的判断
        String cmd = message.getText(-1);

        MatchResult matchResult = CommandUtil.eq(cmd, "发起俄罗斯轮盘|发起俄罗斯转盘");
        if(message.isTextOrAtBotMsg() && matchResult.isMatched()){
            final String cacheKey = cacheKey(message);
            RussianRouletteGame game = cache.get(cacheKey);
            if (game != null) {
                int size = game.getPlayers().size();
                if(size < maxPlayers){
                    bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText("一场游戏正在招募，你可以回复他的发起消息为:'参加' 即可参加"));
                }else if(size == maxPlayers){
                    bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText("一场游戏正在进行，请稍后"));
                }else{
                    bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText("当前群已发起一场游戏"));
                }
                return true;
            }
            // 发起成功
            RussianRouletteGame russianRouletteGame = new RussianRouletteGame(message.getUserId());
            russianRouletteGame.addPlayer(message.getGroupId(),message.getUserId());
            cache.put(cacheKey,russianRouletteGame);
            List<MessageHolder> messages = new ArrayList<>();
            messages.addAll(MessageHolder.instanceAt(String.valueOf(message.getUserId())));
            messages.addAll(MessageHolder.instanceText(" 发起了俄罗斯轮盘\n发送消息为：参加，即可参加游戏\n玩家轮流发送：`扣动扳机`进行游戏\n弹夹最大容量"
                    + maxBullets
                    + "颗，随机填充1颗子弹\n最多" + maxPlayers + "人，还缺人"
                    + (maxPlayers - russianRouletteGame.getPlayers().size()) + "人"));
            bot.sendGroupMessage(message.getGroupId(), messages);
            return true;
        }
        
        // 对参加游戏的判断
        MatchResult matchResult1 = CommandUtil.eq(cmd, "我要加入|我要参加|参加|参与|加入");
        if(message.isTextOrAtBotMsg() && matchResult1.isMatched()){
//            if (!message.isReplyMsg()) {
//                return false;
//            }
            String cacheKey = cacheKey(message);
            RussianRouletteGame game = cache.get(cacheKey);
            if(game == null){
                return false;
            }

            // 判断回复的消息是否为发起消息
//            String messageId = message.getReplyMsgIds().get(0);
//            final String messageId1 = game.getMessageId();
//            if (Strings.isBlank(messageId) || !messageId.equals(messageId1)) {
//                return false;
//            }
            // 判断不是自己回复自己的发起消息
//            Message msg = bot.getMsg(messageId,2L * 1000L);
//            if(msg == null || msg.getSender() == null || msg.getSender().getUserId() == null 
//                    || msg.getSender().getUserId().equals(message.getUserId())){
//                return false;
//            }
            if(game.getUserId().equals(message.getUserId())){
                return false;
            }
            
            
            if(game.getPlayers().size() == maxPlayers){
                bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText("当前群已开始游戏，无法再参加"));
                return true;
            }
            // 参加成功
            game.addPlayer(message.getGroupId(),message.getUserId());
            RussianRouletteGame.Player currentPlayer = game.getCurrentPlayer();
            cache.refreshKey(cacheKey);
            List<MessageHolder> messages = new ArrayList<>();
            messages.addAll(MessageHolder.instanceAt(String.valueOf(message.getSender().getUserId())));
            messages.addAll(MessageHolder.instanceText(" 参加了游戏，对局开始\n请"));
            messages.addAll(MessageHolder.instanceAt(String.valueOf(currentPlayer.getUserId())));
            messages.addAll(MessageHolder.instanceText(" 先手"));
            bot.sendGroupMessage(message.getGroupId(),messages);
            return true;
        }

        MatchResult matchResult2 = CommandUtil.eq(cmd, "扣动扳机|开枪|开火|pull the trigger!|pull the trigger|PULL THE TRIGGER!|PULL THE TRIGGER");
        if(message.isTextOrAtBotMsg() && matchResult2.isMatched()){
            String cacheKey = cacheKey(message);
            RussianRouletteGame game = cache.get(cacheKey);
            if(game == null){
                return false;
            }
            final List<RussianRouletteGame.Player> players = game.getPlayers();
            if(CollectionUtils.isEmpty(players) || players.size() < maxPlayers){
                return false;
            }
            boolean f = false;
            for (RussianRouletteGame.Player player : players) {
                if(player.getGroupId().equals(message.getGroupId()) && player.getUserId().equals(message.getUserId())){
                    f = true;
                    break;
                }
            }
            if(!f){
                return false;
            }
            final RussianRouletteGame.Player currentPlayer = game.getCurrentPlayer();
            if(!currentPlayer.getGroupId().equals(message.getGroupId())){
                return false;
            }
            if(!currentPlayer.getUserId().equals(message.getUserId())){
                bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText("当前不是你的回合"));
                return true;
            }
            RussianRouletteGame.Player player = game.nextPlayer();
            
            if (game.isHit()) {
                cache.remove(cacheKey);
                List<MessageHolder> messages = new ArrayList<>();
                messages.addAll(MessageHolder.instanceText("当前第" + (game.getCurrentPosition() + 1) + "次扣动扳机\n嘭！"));
                messages.addAll(MessageHolder.instanceAt(String.valueOf(message.getSender().getUserId())));
                messages.addAll(MessageHolder.instanceText(" 被击中了！\n"));
                messages.addAll(MessageHolder.instanceAt(String.valueOf(player.getUserId())));
                messages.addAll(MessageHolder.instanceText(" 获得胜利！\n本场游戏结束！"));
                bot.sendGroupMessage(message.getGroupId(),messages);
                
            }else{
                int i = game.nextPosition();
//                game.randomBulletPosition();// 每次扣完，重新摇一下
                cache.refreshKey(cacheKey);
                List<MessageHolder> messages = new ArrayList<>();
                messages.addAll(MessageHolder.instanceText("当前第" + i + "次扣动扳机\n"));
                messages.addAll(MessageHolder.instanceAt(String.valueOf(message.getSender().getUserId())));
                messages.addAll(MessageHolder.instanceText(" 未被击中\n接下来请"));
                messages.addAll(MessageHolder.instanceAt(String.valueOf(player.getUserId())));
                messages.addAll(MessageHolder.instanceText(" 扣动扳机！"));
                bot.sendGroupMessage(message.getGroupId(),messages);
            }
            return true;
        }
        
        return false;
    }


    @Data
    public static class RussianRouletteGame{
        private static final Random RANDOM = new Random();


        // 发起消息的messageid
        private String messageId;
        // 发起者的userid
        private Long userId;
        // 玩家集合
        private List<Player> players;
        // 当前回合的玩家下标
        private int currentPlayerIndex;
        // 子弹位置下标
        private int bulletPosition;
        // 已扣动扳机次数 从0开始逐渐加1
        private int currentPosition;
        // 弹夹最大容量
        private int bullets;
        
        public RussianRouletteGame(String messageId,Long userId){
            this.messageId = messageId;
            this.userId = userId;
            currentPosition = 0;
            bullets = maxBullets;
            players = new ArrayList<>(maxPlayers);
            // 随机一位玩家先手
            currentPlayerIndex = RANDOM.nextInt(maxPlayers);
            // 子弹下标随机
            randomBulletPosition();
        }

        public RussianRouletteGame(Long userId){
            this(null,userId);
        }

        public int randomBulletPosition(){
            bulletPosition = RANDOM.nextInt(bullets);
            log.debug("子弹位置已更新 {}",bulletPosition);
            return bulletPosition;
        }

        public boolean isHit(){
//            return (currentPosition % bullets) == bulletPosition;
            return currentPosition == bulletPosition;
        }
        
        public Player nextPlayer(){
            currentPlayerIndex = (currentPlayerIndex + 1) % players.size();
            return getCurrentPlayer();
        }
        public int nextPosition(){
            if(currentPosition >= bullets){
                return currentPosition;
            }
            currentPosition += 1;
            return currentPosition;
        }

//        public int nextPosition(){
//            currentPosition += 1;
//            return currentPosition;
//        }
        
        public void addPlayer(Long groupId,Long userId){
            if (players.size() >= maxPlayers) {
                return;
            }
            players.add(new Player(groupId,userId));
        }
        
        public Player getCurrentPlayer(){
            return players.get(currentPlayerIndex);
        }
        
        @Data
        @AllArgsConstructor
        public static class Player{
            private Long groupId;
            private Long userId;
        }
    }
    
    
}
