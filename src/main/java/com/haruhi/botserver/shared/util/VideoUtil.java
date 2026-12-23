package com.haruhi.botserver.shared.util;

import lombok.extern.slf4j.Slf4j;

import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;

/**
 * 视频处理工具：MP4 改哈希等。
 * <p>
 * 无状态静态工具，不注册到 Spring 容器。
 */
@Slf4j
public final class VideoUtil {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private VideoUtil() {
    }

    /**
     * 在 MP4 文件尾追加一个合法 free box 改哈希（纯字节操作，不破坏内部偏移）
     */
    public static void padMp4(Path file) {
        byte[] nonce = new byte[16];
        SECURE_RANDOM.nextBytes(nonce);
        ByteBuffer box = ByteBuffer.allocate(8 + nonce.length);
        box.putInt(8 + nonce.length);
        box.put("free".getBytes(StandardCharsets.US_ASCII));
        box.put(nonce);
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
            raf.seek(raf.length());
            raf.write(box.array());
        } catch (Exception e) {
            log.warn("视频追加free box失败: {}", file.toAbsolutePath(), e);
        }
    }
}
