package com.haruhi.botserver.features.xparse.service;

import com.haruhi.botserver.features.xparse.handler.TweetParseProvider;
import com.haruhi.botserver.features.xparse.model.TweetMedia;
import com.haruhi.botserver.features.xparse.model.TweetMediaType;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.ImageUtil;
import com.haruhi.botserver.shared.util.VideoUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 推文媒体下载与后置处理
 * <p>
 * 不感知具体解析站点：下载由传入的提供者完成，下载后的改哈希处理统一在这里收口
 * （图片走 {@link ImageUtil#randomizeImageFile}，视频走 {@link VideoUtil#padMp4}）
 */
@Service
@Slf4j
public class TweetMediaService {

    /**
     * 临时目录保留时长：bot 发送消息是异步的，不能发完立刻删
     */
    private static final long TEMP_EXPIRE_MILLIS = 30 * 60 * 1000L;

    /**
     * 清理超过保留时长的临时目录
     */
    public void cleanExpiredTempDirs() {
        File root = new File(FileUtil.getXparseTempDir());
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs == null) {
            return;
        }
        long expireBefore = System.currentTimeMillis() - TEMP_EXPIRE_MILLIS;
        for (File dir : dirs) {
            if (dir.lastModified() > expireBefore) {
                continue;
            }
            try {
                FileUtils.deleteDirectory(dir);
            } catch (Exception e) {
                log.warn("清理推文临时目录失败: {}", dir.getAbsolutePath(), e);
            }
        }
    }

    /**
     * 下载单个媒体到临时目录并做后置处理，失败返回 null
     *
     * @param provider 解析站点提供者（负责实际下载）
     * @param media    媒体项
     * @param workDir  本次推文的临时目录
     * @param index    媒体序号（用于文件名）
     */
    public File download(TweetParseProvider provider, TweetMedia media, Path workDir, int index) {
        String suffix = resolveSuffix(media);
        if (media.type() == TweetMediaType.IMAGE) {
            Path source = workDir.resolve("orig-" + index + suffix);
            Path target = workDir.resolve("media-" + index + suffix);
            if (!provider.download(media.downloadUrl(), source)) {
                return null;
            }
            try {
                if (ImageUtil.randomizeImageFile(source, target)) {
                    Files.deleteIfExists(source);
                    return target.toFile();
                }
            } catch (Exception e) {
                log.warn("图片改哈希失败，使用原文件: {}", source.toAbsolutePath(), e);
            }
            return source.toFile();
        }
        Path target = workDir.resolve("media-" + index + suffix);
        if (!provider.download(media.downloadUrl(), target)) {
            return null;
        }
        VideoUtil.padMp4(target);
        return target.toFile();
    }

    private String resolveSuffix(TweetMedia media) {
        String extension = media.filename() == null ? null : FileUtil.getFileExtension(media.filename());
        if (StringUtils.isBlank(extension) || extension.length() > 5) {
            extension = media.type() == TweetMediaType.VIDEO ? "mp4" : "jpg";
        }
        return "." + extension.toLowerCase();
    }
}
