package com.haruhi.botserver.features.bilibili.handler;

import com.haruhi.botserver.bot.handler.IAllMessageHandler;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.features.bilibili.client.model.bilibili.BilibiliBaseResp;
import com.haruhi.botserver.features.bilibili.client.model.bilibili.PlayUrlInfo;
import com.haruhi.botserver.features.bilibili.client.model.bilibili.VideoDetail;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.SendMsgResp;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.features.bilibili.service.BilibiliService;
import com.haruhi.botserver.features.bilibili.service.BilibiliVideoDownloadService;
import com.haruhi.botserver.infrastructure.concurrent.KeyedLock;
import com.haruhi.botserver.shared.util.LockKeys;
import com.haruhi.botserver.shared.util.StringUtil;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class BilibiliVideoParseHandler implements IAllMessageHandler {

    @Autowired
    private BilibiliService bilibiliService;

    @Autowired
    private WebResourceConfig abstractPathConfig;

    /**
     * 上传视频到QQ的超时时间
     */
    private static final long UPLOAD_TIMEOUT_MILLIS = 20 * 60 * 1000;

    /**
     * 等同一视频上传锁的最长时间 = 上传超时 + 1分钟缓冲：
     * 让等待方一直等到持锁方上传必然结束，从而尽可能命中QQ秒传
     */
    private static final long UPLOAD_LOCK_WAIT_SECONDS = UPLOAD_TIMEOUT_MILLIS / 1000 + 60;

    @Override
    public int weight() {
        return HandlerWeightEnum.W_233.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_233.getName();
    }


    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        // 只可能是纯文本或链接卡片；bvid 提取含短链重定向，有网络 IO，留在 onMessage
        return message.isJsonMsg() || message.isTextMsg();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        String bvid = null;
        if (message.isJsonMsg()) {
            bvid = bilibiliService.getBvidInText(message.getJsons().getFirst());
        }else if(message.isTextMsg()){
            bvid = bilibiliService.getBvidInText(message.getText(-1));
        }

        if (StringUtils.isBlank(bvid)) {
            return false;
        }
        handle(bot, message, bvid);
        return true;
    }

    private void handle(Bot bot, Message message, String bvid) {
        try {
            BilibiliBaseResp<VideoDetail> videoDetail = bilibiliService.getVideoDetail(bvid);
            if (!videoDetail.isSuccess()) {
                return;
            }
            VideoDetail videoDetailData = videoDetail.getData();
            Long cid = videoDetailData.getCidFirst();
            VideoDetail.View videoDetailDataView = videoDetailData.getView();
            if (videoDetailDataView == null) {
//                    DbLog.error(BusinessModuleEnum.BILIBILI,"未查询到视频信息 bvid:{} resp:{}", bvid, videoDetail.getRaw());
                return;
            }

            sendInfoMessage(videoDetailDataView, message, bot);

            String videoBvid = videoDetailDataView.getBvid();
            File bilibiliVideoFile = new File(FileUtil.getBilibiliVideoFileName(videoBvid, cid, BilibiliVideoDownloadService.VIDEO_SUFFIX));

            boolean fileExists = bilibiliVideoFile.exists();
            PlayUrlInfo playUrlInfoData = null;
            if (!fileExists) {
                BilibiliBaseResp<PlayUrlInfo> playUrlInfo = bilibiliService.getPlayUrlInfo(videoDetailDataView.getBvid(), videoDetailDataView.getAid(), cid);
                playUrlInfoData = playUrlInfo.getData();
                if (playUrlInfoData == null || playUrlInfoData.getDownloadUrls().isEmpty()) {
//                    DbLog.error(BusinessModuleEnum.BILIBILI,"未查询到视频下载链接信息 bvid:{} resp:{}", bvid, playUrlInfo.getRaw());
                    return;
                }
            }

            if (!fileExists) {
                // 同一个 bvid+cid 串行下载：等待期间若别人已经下完，下面的 exists 会直接复用文件
                KeyedLock.Handle lock = KeyedLock.tryAcquire(BilibiliVideoDownloadService.lockKey(videoBvid, cid),
                        BilibiliVideoDownloadService.DOWNLOAD_LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
                if (lock == null) {
                    log.warn("等待同一视频下载超时，本次跳过 bvid:{} cid:{}", videoBvid, cid);
                    return;
                }
                // 下载放到锁内（上传使用独立的上传锁串行，不占用下载锁）
                try (lock) {
                    // 锁内二次检查：等待期间可能已被其他线程/其他链路下载完成
                    if (!bilibiliVideoFile.exists()) {
                        // 判断视频时长是否超过下载限制
                        long downloadDurationLimit = getDurationLimit(ConfigKey.BILIBILI_DOWNLOAD_VIDEO_DURATION_LIMIT);
                        if (videoDetailDataView.getDuration() > downloadDurationLimit) {
                            log.error("视频时长超过下载限制 {} 视频时长：{} 限制时长：{}", videoBvid, videoDetailDataView.getDuration(), downloadDurationLimit);
                            return;
                        }

                        log.info("开始下载b站视频 {} urls:{}", videoBvid, playUrlInfoData.getDownloadUrls());
                        long l = System.currentTimeMillis();
                        downloadToFile(playUrlInfoData, bilibiliVideoFile);
                        log.info("下载b站视频完成 cost:{}", (System.currentTimeMillis() - l));
                    }
                }
            }

            long uploadDurationLimit = getDurationLimit(ConfigKey.BILIBILI_UPLOAD_VIDEO_DURATION_LIMIT);
            if (videoDetailDataView.getDuration() > uploadDurationLimit) {
                log.error("视频时长超过上传限制 {} 视频时长：{} 限制时长：{}",videoDetailDataView.getBvid(),videoDetailDataView.getDuration(),uploadDurationLimit);
                return;
            }
            // 同一视频上传串行：前一个上传完成后QQ侧已有该文件，后续请求可直接秒传，避免并发重复上传
            KeyedLock.Handle uploadLock = KeyedLock.tryAcquire(
                    LockKeys.bilibiliVideoUpload(videoBvid, cid),
                    UPLOAD_LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
            if (uploadLock == null) {
                // 等待超时不死等，降级为直接上传，避免用户已收到信息卡片却收不到视频
                log.warn("等待同一视频上传锁超时，降级为直接上传 bvid:{} cid:{}", videoBvid, cid);
                uploadFileToQq(bot, message, bilibiliVideoFile);
                return;
            }
            try (uploadLock) {
                uploadFileToQq(bot, message, bilibiliVideoFile);
            }
        }catch (Exception e) {
            DbLog.error(BusinessModuleEnum.BILIBILI,"解析b站视频异常", e);
        }
    }

    public long getDurationLimit(ConfigKey key) {
        return Configs.getInt(key, Integer.parseInt(key.getDefaultValue()));
    }

    /**
     * 调用方必须已持有该视频的下载锁。
     * <p>
     * 先下到 {@code .downloading} 临时文件，成功后再改名成正式文件：
     * 下载中断时正式文件不会出现，避免半成品被 {@code exists()} 当成"已下载"后上传给用户
     */
    private void downloadToFile(PlayUrlInfo playUrlInfo, File target) {
        FileUtil.mkdirs(target.getParent());
        File downloading = new File(target.getAbsolutePath() + "." + BilibiliVideoDownloadService.DOWNLOADING_SUFFIX);
        if (downloading.exists() && !downloading.delete()) {
            log.warn("删除残留的下载临时文件失败 {}", downloading.getAbsolutePath());
        }
        try {
            bilibiliService.downloadVideo(playUrlInfo, downloading, BilibiliVideoDownloadService.DOWNLOAD_TIMEOUT_MILLIS);
            if (!downloading.renameTo(target)) {
                throw new IllegalStateException("视频文件重命名失败：" + target.getAbsolutePath());
            }
        } catch (Exception e) {
            if (downloading.exists() && !downloading.delete()) {
                log.warn("清理下载失败的临时文件失败 {}", downloading.getAbsolutePath());
            }
            throw e;
        }
    }

    private void sendInfoMessage(VideoDetail.View videoDetailDataView, Message message, Bot bot){
        MessageHolder imageMessageHolder = MessageHolder.instanceImage(videoDetailDataView.getPic());

        StringBuilder infoBuilder = new StringBuilder();
        infoBuilder.append("标题：").append(videoDetailDataView.getTitle());
        String desc = videoDetailDataView.getDesc();
        if (StringUtils.isNotBlank(desc)) {
            infoBuilder.append("\n");
            int endIndex = 100;
            infoBuilder.append("简介：").append(StringUtil.substring(desc, endIndex))
                    .append(desc.length() > endIndex ? "..." : "");
        }
        infoBuilder.append("\n");
        infoBuilder.append("时长：").append(DateTimeUtil.formatDuration(videoDetailDataView.getDuration(), TimeUnit.SECONDS));
        VideoDetail.View.Owner owner = videoDetailDataView.getOwner();
        if (owner != null) {
            infoBuilder.append("\n");
            infoBuilder.append("UP主：").append(owner.getName());
        }
        Long pubdate = videoDetailDataView.getPubdate();
        if (pubdate != null) {
            String formatDate = "";
            if (String.valueOf(pubdate).length() == 10) {
                formatDate = DateTimeUtil.dateTimeFormat(pubdate * 1000, DateTimeUtil.PatternEnum.yyyyMMddHHmmss);
            }else{
                formatDate = DateTimeUtil.dateTimeFormat(pubdate, DateTimeUtil.PatternEnum.yyyyMMddHHmmss);
            }
            infoBuilder.append("\n");
            infoBuilder.append("发布时间：").append(formatDate);
        }

//        infoBuilder.append("\n");
//        infoBuilder.append("视频链接：https://www.bilibili.com/video/").append(videoDetailDataView.getBvid());
        List<MessageHolder> textMessageHolder = MessageHolder.instanceText(infoBuilder.toString());
        textMessageHolder.add(0, imageMessageHolder);

        bot.sendMessage(message.getUserId(),message.getGroupId(),message.getMessageType(), textMessageHolder);
    }

    private void uploadFileToQq(Bot bot, Message message,File bilibiliVideoFile) {
        String fileName = bilibiliVideoFile.getName();
        String absolutePath = bilibiliVideoFile.getAbsolutePath();
        log.info("qq客户端开始上传视频 {}", absolutePath);
        long l = System.currentTimeMillis();

        MessageHolder messageHolder = MessageHolder.instanceVideo(Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT) ? "file://" + absolutePath : abstractPathConfig.webVideoBiliPath() + "/" + fileName);
        SyncResponse<SendMsgResp> response = bot.sendSyncMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), Arrays.asList(messageHolder), UPLOAD_TIMEOUT_MILLIS);

        log.info("qq客户端上传视频完成 cost:{} resp:{}", System.currentTimeMillis()-l,response.getRaw());
    }


}
