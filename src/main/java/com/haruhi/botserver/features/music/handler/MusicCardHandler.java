package com.haruhi.botserver.features.music.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.infrastructure.cache.CacheMap;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.features.music.client.model.music163.Song;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.features.music.service.AbstractMusicService;
import com.haruhi.botserver.features.music.service.MusicServiceFactory;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.ibatis.javassist.tools.rmi.ObjectNotFoundException;
import org.apache.logging.log4j.util.Strings;
import org.springframework.stereotype.Component;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

//@Component
@Slf4j
public class MusicCardHandler implements IAllMessageHandler {

    private static int expireTime = 60;
    private static CacheMap<String, List<Song>> cache = new CacheMap<>(expireTime, TimeUnit.SECONDS,800);

    @Override
    public int weight() {
        return HandlerWeightEnum.W_380.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_380.getName();
    }

    private String getKey(Message message){
        return getKey(message.getSelfId(),message.getUserId(),message.getGroupId());
    }

    private String getKey(Long selfId,Long userId, Long groupId){
        String gid = groupId == null ? "" : String.valueOf(groupId);
        return String.valueOf(selfId) + userId + "-" + gid;
    }

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        Integer index = null;
        try {
            index = Integer.valueOf(message.getRawMessage().replace(" ",""));
        }catch (Exception e){}

        String key = getKey(message);
        List<Song> songs = cache.get(key);
        if(songs != null && index == null){
            String songName = getSongName(message.getRawMessage());
            if(Strings.isNotBlank(songName)){
                // 表示再次点歌
                search(bot,message,songName);
                return true;
            }
            // 存在缓存 但是输入的不是纯数字并且不是再次点歌 返回false，继续往下匹配
            return false;
        }else if(songs != null){
            // 存在缓存 输入了纯数字
            if(index <= 0 || index > songs.size()){
                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText("不存在序号" + index + "的歌曲"));
                return true;
            }
            // 若这里删除缓存，那么一次搜索只能点一次歌
            // 若不删除，那么在缓存 存在期间，都可以通过输入纯数字持续点歌
            // cache.remove(key);
            doSendMusicCard(bot,message,songs,index);
            return true;
        }else{
            // 不存在缓存
            String songName = getSongName(message.getRawMessage());
            if(Strings.isNotBlank(songName)){
                // 匹配上命令 开始搜索歌曲
                search(bot,message,songName);
                return true;
            }
        }
        return false;
    }
    private void search(Bot bot,Message message,String songName){
        bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText("开始搜索歌曲：" + songName));
        doSearch(bot,message,songName);
    }

    /**
     * 点歌命令：只认别名，不限制参数数量——歌名常带空格（"点歌 千本樱 初音"），
     * 加严格的数量约束会把这类消息直接打成未命中。
     * <p>
     * 注意：歌名仍只取第一个词，与旧 {@code prefixArgs} 的行为一致；要给 search 拼回整句，
     * 把 {@link #getSongName(String)} 换成 {@code String.join(" ", args)} 即可，但那会改变搜索词。
     */
    private static final CommandSpec CMD = CommandSpec.aliases("点歌");

    private String getSongName(String command){
        MatchResult<List<String>> listMatchResult = CommandUtil.matchCommand(command, CMD);
        return listMatchResult.isMatched() ? listMatchResult.getArg(0) : null;
    }

    private void doSearch(Bot bot, Message message, String musicName) {
        try {
            List<Song> res = MusicServiceFactory.getMusicService(MusicServiceFactory.MusicType.cloudMusic).searchMusic(musicName);
            if(CollectionUtils.isEmpty(res)){
                bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText("未找到歌曲：" + musicName));
                return;
            }
            if(res.size() == 1){
                // 搜索结果只有一条，直接发送这个音乐卡片
                sendMusicCard(bot,message,res,0,true);
                return;
            }
            // 将搜索结果保存到缓存
            cache.put(getKey(message),res);
            if(message.isGroupMsg()){
                sendGroup(bot,message,res,musicName);
            }else if(message.isPrivateMsg()){
                sendPrivate(bot,message,res,musicName);
            }
        } catch (Exception e) {
            log.error("搜索歌曲发生异常",e);
        }
    }

    private void sendGroup(Bot bot,Message message,List<Song> songs,String songName){
        int size = songs.size();
        List<ForwardMsgItem> forwardMsgs = new ArrayList<>(size + 1);

        ForwardMsgItem instance0 = ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(), MessageHolder.instanceText(
                MessageFormat.format("搜索【{0}】成功！接下来请在{1}秒内发送纯数字序号选择歌曲", songName, String.valueOf(expireTime))
        ));
        forwardMsgs.add(instance0);

        for (int i = 0; i < size; i++) {
            Song e = songs.get(i);
            ForwardMsgItem instance = ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(), MessageHolder.instanceText(
                    MessageFormat.format("{0}：{1}\n歌手：{2}\n专辑：{3}",String.valueOf(i + 1),e.getName(),e.getArtists(),e.getAlbumName())
            ));
            forwardMsgs.add(instance);
        }
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), forwardMsgs);
    }
    private void sendPrivate(Bot bot,Message message,List<Song> songs,String songName){
        StringBuilder stringBuilder = new StringBuilder(MessageFormat.format("搜索【{0}】成功！接下来请在{1}秒内发送纯数字序号选择歌曲\n\n",songName,String.valueOf(expireTime)));
        int size = songs.size();
        for (int i = 0; i < size; i++) {
            Song e = songs.get(i);
            stringBuilder.append(MessageFormat.format("{0}：{1}\n歌手：{2}\n专辑：{3}\n\n",String.valueOf(i + 1),e.getName(),e.getArtists(),e.getAlbumName()));
        }
        bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),MessageHolder.instanceText(stringBuilder.toString()));
    }

    private void doSendMusicCard(Bot bot, Message message, List<Song> songs, Integer index) {
        try {
            sendMusicCard(bot,message,songs,index - 1,true);
        } catch (ObjectNotFoundException e) {
            log.error("发送音乐卡片异常",e);
        }
    }

    private void sendMusicCard(Bot bot, Message message, List<Song> songs, Integer index, boolean checked) throws ObjectNotFoundException {
        AbstractMusicService musicService = MusicServiceFactory.getMusicService(MusicServiceFactory.MusicType.cloudMusic);
        List<MessageHolder> music = musicService.createMusicCq(songs, index,checked);
        if (CollectionUtils.isEmpty(music)) {
            return;
        }
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), music);
    }


}
