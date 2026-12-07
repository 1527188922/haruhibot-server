package com.haruhi.botserver.features.bilibili.service;

import com.haruhi.botserver.features.bilibili.client.model.bilibili.BilibiliBaseResp;
import com.haruhi.botserver.features.bilibili.client.model.bilibili.PlayUrlInfo;
import com.haruhi.botserver.features.bilibili.model.BilibiliVideoDownloadSnapshot;
import com.haruhi.botserver.features.bilibili.model.BilibiliVideoDownloadTask;
import com.haruhi.botserver.features.bilibili.persistence.entity.BilibiliVideoSqlite;
import com.haruhi.botserver.infrastructure.concurrent.KeyedLock;
import com.haruhi.botserver.infrastructure.concurrent.ThreadPoolUtil;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.error.BusinessException;
import com.haruhi.botserver.shared.util.FileUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * b站视频下载任务
 * <p>
 * 与JM任务队列一样只在内存中：任务状态不持久化，重启即清空；
 * "是否已下载"始终以本地磁盘上的文件为准。
 * <p>
 * 同一个 bvid+cid 只允许有一个正在下载的任务（任务id就是 bvid_cid）。
 */
@Service
@Slf4j
public class BilibiliVideoDownloadService {

    /**
     * 本地视频文件后缀，{@link com.haruhi.botserver.features.bilibili.handler.BilibiliVideoParseHandler}
     * 也使用这个值写文件
     */
    public static final String VIDEO_SUFFIX = "mp4";

    /**
     * 下载中的临时文件后缀：下载完成后才改名成正式文件，
     * 避免下载中途（或被中断的下载）被当成"已下载"
     */
    public static final String DOWNLOADING_SUFFIX = "downloading";

    /**
     * 下载超时：hutool 的 timeout 传 -1 是永不超时，一旦连接卡死会永久占着下载锁，
     * 导致等同一视频的线程跟着一起卡住，所以必须给一个有限值
     */
    public static final int DOWNLOAD_TIMEOUT_MILLIS = 30 * 60 * 1000;

    /**
     * 等同一视频下载锁的最长时间。
     * <p>
     * 取值 = 下载超时 + 1 分钟缓冲：等待方和被等待方是同一个视频，
     * 让等待方一直等到下载必然结束（成功或失败），才能保证它拿到锁后一定能复用文件，
     * 而不是等一半放弃、导致用户只收到信息卡片却没有视频
     */
    public static final long DOWNLOAD_LOCK_WAIT_SECONDS = DOWNLOAD_TIMEOUT_MILLIS / 1000 + 60;

    /**
     * 已完成任务最多保留的条数（页面上的"最近完成"）
     */
    private static final int MAX_FINISHED_TASKS = 20;

    private static final String STATUS_NAME_RUNNING = "下载中";
    private static final String STATUS_NAME_SUCCESS = "已完成";
    private static final String STATUS_NAME_FAIL = "失败";

    @Autowired
    private BilibiliService bilibiliService;

    /**
     * 任务表，key: bvid_cid
     */
    private final Map<String, BilibiliVideoDownloadTask> tasks = new ConcurrentHashMap<>();

    /**
     * 任务变化通知（进度/状态变化时置脏），由推送服务注册
     */
    private volatile Runnable changeNotifier;

    public void setChangeNotifier(Runnable changeNotifier) {
        this.changeNotifier = changeNotifier;
    }

    /**
     * 视频本地文件，即 {@link FileUtil#getBilibiliVideoFileName(String, Long, String)}
     */
    public File videoFile(BilibiliVideoSqlite entity) {
        return new File(FileUtil.getBilibiliVideoFileName(entity.getBvid(), entity.getCid(), VIDEO_SUFFIX));
    }

    /**
     * 同一个 bvid+cid 的下载互斥 key。
     * <p>
     * 群消息链路（{@link com.haruhi.botserver.features.bilibili.handler.BilibiliVideoParseHandler}）
     * 与 WebUI 链路必须用同一个 key，否则两条链路会同时往同一个目标文件写
     */
    public static String lockKey(String bvid, Long cid) {
        return "bilibili:video:" + BilibiliVideoDownloadTask.taskId(bvid, cid);
    }

    public boolean isDownloaded(BilibiliVideoSqlite entity) {
        if (Objects.isNull(entity) || StringUtils.isBlank(entity.getBvid()) || Objects.isNull(entity.getCid())) {
            return false;
        }
        return videoFile(entity).exists();
    }

    /**
     * 删除本地视频文件（含下载中断残留的临时文件）
     *
     * @return 正式视频文件是否确实被删除（文件本来就不存在、或删除失败时返回false）
     */
    public boolean deleteVideoFile(BilibiliVideoSqlite entity) {
        if (Objects.isNull(entity)) {
            return false;
        }
        File target = videoFile(entity);
        File downloading = new File(target.getAbsolutePath() + "." + DOWNLOADING_SUFFIX);
        if (downloading.exists() && !downloading.delete()) {
            log.warn("删除下载临时文件失败 {}", downloading.getAbsolutePath());
        }
        if (!target.exists()) {
            return false;
        }
        if (target.delete()) {
            return true;
        }
        log.warn("删除视频文件失败（可能正在被占用）{}", target.getAbsolutePath());
        return false;
    }

    /**
     * 某条视频当前正在下载的任务，没有则返回null
     */
    public BilibiliVideoDownloadTask runningTask(String bvid, Long cid) {
        if (StringUtils.isBlank(bvid) || Objects.isNull(cid)) {
            return null;
        }
        BilibiliVideoDownloadTask task = tasks.get(BilibiliVideoDownloadTask.taskId(bvid, cid));
        return task != null && task.isRunning() ? copy(task) : null;
    }

    /**
     * 某条视频最近一次下载任务（含已完成），没有则返回null
     */
    public BilibiliVideoDownloadTask lastTask(String bvid, Long cid) {
        if (StringUtils.isBlank(bvid) || Objects.isNull(cid)) {
            return null;
        }
        BilibiliVideoDownloadTask task = tasks.get(BilibiliVideoDownloadTask.taskId(bvid, cid));
        return Objects.isNull(task) ? null : copy(task);
    }

    /**
     * 开始下载。
     * <p>
     * 同一个 bvid+cid 已存在进行中的任务、或本地文件已存在时直接拒绝
     */
    public BilibiliVideoDownloadTask start(BilibiliVideoSqlite entity) {
        if (Objects.isNull(entity) || StringUtils.isBlank(entity.getBvid()) || Objects.isNull(entity.getCid())) {
            throw new BusinessException("视频信息不完整，无法下载");
        }
        String taskId = BilibiliVideoDownloadTask.taskId(entity.getBvid(), entity.getCid());
        BilibiliVideoDownloadTask exist = tasks.get(taskId);
        if (Objects.nonNull(exist) && exist.isRunning()) {
            throw new BusinessException("该视频正在下载中，请勿重复提交");
        }
        if (isDownloaded(entity)) {
            throw new BusinessException("该视频已下载，无需重复下载");
        }

        BilibiliVideoDownloadTask task = new BilibiliVideoDownloadTask();
        task.setTaskId(taskId);
        task.setVideoId(entity.getId());
        task.setBvid(entity.getBvid());
        task.setCid(entity.getCid());
        task.setAvid(entity.getAvid());
        task.setTitle(entity.getTitle());
        task.setCoverUrl(entity.getPic());
        task.setFileName(videoFile(entity).getName());
        task.setStatus(BilibiliVideoDownloadTask.STATUS_RUNNING);
        task.setStatusName(STATUS_NAME_RUNNING);
        task.setStartTime(System.currentTimeMillis());
        tasks.put(taskId, task);
        trimFinished();
        notifyChange();

        ThreadPoolUtil.getHandleCommandPool().execute(() -> doDownload(entity, task));
        return copy(task);
    }

    private void doDownload(BilibiliVideoSqlite entity, BilibiliVideoDownloadTask task) {
        long start = System.currentTimeMillis();
        try {
            KeyedLock.Handle lock = KeyedLock.tryAcquire(lockKey(entity.getBvid(), entity.getCid()),
                    DOWNLOAD_LOCK_WAIT_SECONDS, TimeUnit.SECONDS);
            if (lock == null) {
                throw new BusinessException("等待该视频的其他下载任务超时，请稍后重试");
            }
            // 锁内只做下载，进度/状态更新放到锁外，避免推送线程与下载线程互相等待
            boolean skipped;
            try (lock) {
                File target = videoFile(entity);
                // 拿到锁后必须重新确认：等待期间可能已被群消息链路下载完成
                skipped = target.exists();
                if (!skipped) {
                    downloadToFile(entity, target);
                }
            }
            synchronized (task) {
                task.setStatus(BilibiliVideoDownloadTask.STATUS_SUCCESS);
                task.setStatusName(STATUS_NAME_SUCCESS);
                task.setEndTime(System.currentTimeMillis());
                task.setCostMillis(task.getEndTime() - start);
                task.setMessage(skipped ? "视频文件已存在，跳过下载" : null);
            }
            notifyChange();
            log.info("webui下载b站视频完成 bvid:{} cid:{} skipped:{} cost:{}",
                    entity.getBvid(), entity.getCid(), skipped, System.currentTimeMillis() - start);
        } catch (Exception e) {
            synchronized (task) {
                task.setStatus(BilibiliVideoDownloadTask.STATUS_FAIL);
                task.setStatusName(STATUS_NAME_FAIL);
                task.setEndTime(System.currentTimeMillis());
                task.setCostMillis(task.getEndTime() - start);
                task.setMessage(StringUtils.defaultIfBlank(e.getMessage(), e.getClass().getSimpleName()));
            }
            notifyChange();
            DbLog.error(BusinessModuleEnum.BILIBILI, "webui下载b站视频失败 bvid:{} cid:{}", entity.getBvid(), entity.getCid(), e);
        }
    }

    /**
     * 调用方必须已持有该视频的下载锁。
     * <p>
     * 先下到临时文件再改名成正式文件：下载中断时正式文件不会出现，
     * 下次 {@link #isDownloaded} 能正确判定为"未下载"
     */
    private void downloadToFile(BilibiliVideoSqlite entity, File target) {
        // 调用getPlayUrlInfo获取下载链接，同时会把响应raw更新到 play_url_raw
        BilibiliBaseResp<PlayUrlInfo> playUrlResp = bilibiliService.getPlayUrlInfo(entity.getBvid(), entity.getAvid(), entity.getCid());
        String url = Objects.isNull(playUrlResp) || Objects.isNull(playUrlResp.getData())
                ? null : playUrlResp.getData().getDurlFirst();
        if (StringUtils.isBlank(url)) {
            throw new BusinessException("未获取到视频下载链接");
        }
        FileUtil.mkdirs(target.getParent());
        File downloading = new File(target.getAbsolutePath() + "." + DOWNLOADING_SUFFIX);
        if (downloading.exists() && !downloading.delete()) {
            log.warn("删除残留的下载临时文件失败 {}", downloading.getAbsolutePath());
        }
        log.info("webui开始下载b站视频 bvid:{} cid:{} -> {}", entity.getBvid(), entity.getCid(), target.getAbsolutePath());
        try {
            // 不关心下载进度：不统计总字节数/已下载字节数，只按状态推送
            bilibiliService.downloadVideo(url, downloading, DOWNLOAD_TIMEOUT_MILLIS);
            if (!downloading.renameTo(target)) {
                throw new BusinessException("视频文件重命名失败：" + target.getAbsolutePath());
            }
        } catch (Exception e) {
            if (downloading.exists() && !downloading.delete()) {
                log.warn("删除下载失败的临时文件失败 {}", downloading.getAbsolutePath());
            }
            throw e;
        }
    }

    /**
     * 任务快照，供WebSocket推送与页面轮询使用
     */
    public BilibiliVideoDownloadSnapshot snapshot() {
        List<BilibiliVideoDownloadTask> all = tasks.values().stream().map(this::copy).toList();
        List<BilibiliVideoDownloadTask> running = all.stream()
                .filter(BilibiliVideoDownloadTask::isRunning)
                .sorted(Comparator.comparing(BilibiliVideoDownloadTask::getStartTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        List<BilibiliVideoDownloadTask> finished = all.stream()
                .filter(task -> !task.isRunning())
                .sorted(Comparator.comparing(BilibiliVideoDownloadTask::getEndTime,
                        Comparator.nullsLast(Comparator.naturalOrder())).reversed())
                .toList();

        BilibiliVideoDownloadSnapshot.Counters counters = new BilibiliVideoDownloadSnapshot.Counters();
        counters.setRunning(running.size());
        counters.setSuccess((int) finished.stream().filter(task -> BilibiliVideoDownloadTask.STATUS_SUCCESS.equals(task.getStatus())).count());
        counters.setFail((int) finished.stream().filter(task -> BilibiliVideoDownloadTask.STATUS_FAIL.equals(task.getStatus())).count());

        BilibiliVideoDownloadSnapshot snapshot = new BilibiliVideoDownloadSnapshot();
        snapshot.setCounters(counters);
        snapshot.setRunningList(new ArrayList<>(running));
        snapshot.setFinishedList(new ArrayList<>(finished));
        return snapshot;
    }

    /**
     * 清理掉最早的已完成任务，只保留最近 {@link #MAX_FINISHED_TASKS} 条
     */
    private void trimFinished() {
        List<BilibiliVideoDownloadTask> finished = tasks.values().stream()
                .filter(task -> !task.isRunning())
                .sorted(Comparator.comparing(BilibiliVideoDownloadTask::getEndTime,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        if (CollectionUtils.size(finished) <= MAX_FINISHED_TASKS) {
            return;
        }
        finished.subList(0, finished.size() - MAX_FINISHED_TASKS).forEach(task -> tasks.remove(task.getTaskId()));
    }

    private void notifyChange() {
        Runnable notifier = this.changeNotifier;
        if (Objects.nonNull(notifier)) {
            notifier.run();
        }
    }

    /**
     * 拷贝一份任务，避免推送线程读到正在被下载线程修改的对象
     */
    private BilibiliVideoDownloadTask copy(BilibiliVideoDownloadTask task) {
        BilibiliVideoDownloadTask copy = new BilibiliVideoDownloadTask();
        synchronized (task) {
            copy.setTaskId(task.getTaskId());
            copy.setVideoId(task.getVideoId());
            copy.setBvid(task.getBvid());
            copy.setCid(task.getCid());
            copy.setAvid(task.getAvid());
            copy.setTitle(task.getTitle());
            copy.setCoverUrl(task.getCoverUrl());
            copy.setFileName(task.getFileName());
            copy.setStatus(task.getStatus());
            copy.setStatusName(task.getStatusName());
            copy.setStartTime(task.getStartTime());
            copy.setEndTime(task.getEndTime());
            copy.setCostMillis(task.getCostMillis());
            copy.setMessage(task.getMessage());
        }
        return copy;
    }
}
