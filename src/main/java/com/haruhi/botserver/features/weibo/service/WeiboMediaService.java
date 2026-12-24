package com.haruhi.botserver.features.weibo.service;

import com.haruhi.botserver.features.weibo.model.WeiboMedia;
import com.haruhi.botserver.features.weibo.model.WeiboMediaType;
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
import java.util.Locale;

/**
 * 微博媒体下载与后置处理
 * <p>
 * 图片走 {@link ImageUtil#randomizeImageFile} 改哈希（避免 QQ 按文件哈希秒传/去重），
 * 视频走 {@link VideoUtil#padMp4} 追加 free box
 */
@Service
@Slf4j
public class WeiboMediaService {

    /**
     * 临时目录保留时长：bot 发送消息是异步的，不能发完立刻删
     */
    private static final long TEMP_EXPIRE_MILLIS = 30 * 60 * 1000L;

    private final WeiboApiService weiboApiService;

    public WeiboMediaService(WeiboApiService weiboApiService) {
        this.weiboApiService = weiboApiService;
    }

    /**
     * 清理超过保留时长的临时目录
     */
    public void cleanExpiredTempDirs() {
        File root = new File(FileUtil.getWeiboTempDir());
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
                log.warn("清理微博临时目录失败: {}", dir.getAbsolutePath(), e);
            }
        }
    }

    /**
     * 下载单个媒体到临时目录并做后置处理，失败返回 null
     */
    public File download(WeiboMedia media, Path workDir, int index) {
        String suffix = resolveSuffix(media);
        if (media.type() == WeiboMediaType.IMAGE) {
            Path source = workDir.resolve("orig-" + index + suffix);
            Path target = workDir.resolve("media-" + index + suffix);
            if (!weiboApiService.downloadMedia(media.url(), source)) {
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
        if (!weiboApiService.downloadMedia(media.url(), target)) {
            return null;
        }
        VideoUtil.padMp4(target);
        return target.toFile();
    }

    private String resolveSuffix(WeiboMedia media) {
        String extension = media.filename() == null ? null : FileUtil.getFileExtension(media.filename());
        if (StringUtils.isBlank(extension) || extension.length() > 5) {
            extension = media.type() == WeiboMediaType.VIDEO ? "mp4" : "jpg";
        }
        return "." + extension.toLowerCase(Locale.ROOT);
    }
}
