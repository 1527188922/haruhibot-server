package com.haruhi.botserver.features.reply.support;

import com.haruhi.botserver.features.reply.model.CustomReplyTypeEnum;
import com.haruhi.botserver.shared.util.FileUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件存储的边界：扩展名白名单、落盘路径、孤儿文件清理。
 */
class CustomReplyFileStoreTest {

    private final CustomReplyFileStore fileStore = new CustomReplyFileStore();
    private final List<Path> createdFiles = new ArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (Path file : createdFiles) {
            Files.deleteIfExists(file);
        }
        createdFiles.clear();
    }

    @Test
    void rejectsEmptyFile() {
        assertEquals("上传的文件是空的", fileStore.validate(CustomReplyTypeEnum.image, null));
        assertEquals("上传的文件是空的", fileStore.validate(CustomReplyTypeEnum.image,
                new FakeMultipartFile("a.png", 0)));
    }

    @Test
    void checksExtensionAgainstType() {
        // 合法：图片 png、语音 silk
        assertNull(fileStore.validate(CustomReplyTypeEnum.image, new FakeMultipartFile("a.PNG", 10)));
        assertNull(fileStore.validate(CustomReplyTypeEnum.record, new FakeMultipartFile("a.silk", 10)));

        // 不合法：图片不接受 mp4，语音不接受 png，无扩展名也拒绝
        assertTrue(fileStore.validate(CustomReplyTypeEnum.image, new FakeMultipartFile("a.mp4", 10))
                .contains("图片只支持"));
        assertTrue(fileStore.validate(CustomReplyTypeEnum.record, new FakeMultipartFile("a.png", 10))
                .contains("语音只支持"));
        assertTrue(fileStore.validate(CustomReplyTypeEnum.video, new FakeMultipartFile("noext", 10))
                .contains("视频只支持"));
    }

    @Test
    void extensionListIsExposedForWebui() {
        Set<String> imageExtensions = fileStore.supportedExtensions().get(CustomReplyTypeEnum.image);
        assertNotNull(imageExtensions);
        assertTrue(imageExtensions.contains("png"));
        // text 不需要文件，不应出现在上传类型里
        assertNull(fileStore.supportedExtensions().get(CustomReplyTypeEnum.text));
    }

    /**
     * 落盘位置：直接放在 customReply 目录下（不再按类型分子目录，避免线上文件需要迁移）
     */
    @Test
    void storesFileDirectlyUnderCustomReplyDir() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "猫猫.PNG", "image/png",
                "fake".getBytes(StandardCharsets.UTF_8));

        String relativePath = fileStore.store(CustomReplyTypeEnum.image, file);
        Path stored = Path.of(FileUtil.getCustomReplyDir(), relativePath);
        createdFiles.add(stored);

        assertTrue(Files.exists(stored), "文件应已落盘：" + stored);
        assertTrue(!relativePath.contains("/"), "不应再按类型分子目录：" + relativePath);
        assertTrue(relativePath.endsWith(".png"), "扩展名应转小写且保留：" + relativePath);
    }

    /**
     * 只删"没被引用 + 超过 24 小时"的文件
     */
    @Test
    void cleanupRemovesOnlyExpiredOrphans() throws Exception {
        Path orphan = writeFile("orphan-" + System.nanoTime() + ".png", true);
        Path referenced = writeFile("used-" + System.nanoTime() + ".png", true);
        Path fresh = writeFile("fresh-" + System.nanoTime() + ".png", false);
        Path unknownExtension = writeFile("readme-" + System.nanoTime() + ".md", true);

        List<String> referencedPaths = List.of(
                Path.of(FileUtil.getCustomReplyDir()).relativize(referenced).toString().replace('\\', '/'));
        CustomReplyFileStore.CleanupResult result = fileStore.cleanupOrphans(referencedPaths);

        assertTrue(result.deleted() >= 1);
        assertTrue(!Files.exists(orphan), "过期且未被引用的文件应该被删除");
        assertTrue(Files.exists(referenced), "被引用的文件不能删");
        assertTrue(Files.exists(fresh), "24 小时内新建的文件不能删");
        assertTrue(Files.exists(unknownExtension), "扩展名不在白名单的文件不能删");
    }

    /**
     * @param expired true 表示把修改时间改成 2 天前
     */
    private Path writeFile(String relativePath, boolean expired) throws Exception {
        Path path = Path.of(FileUtil.getCustomReplyDir(), relativePath);
        Files.createDirectories(path.getParent());
        Files.writeString(path, "test");
        if (expired) {
            Files.setLastModifiedTime(path, FileTime.fromMillis(System.currentTimeMillis() - 48 * 60 * 60 * 1000));
        }
        createdFiles.add(path);
        return path;
    }

    /**
     * 只用于体积校验的假文件，避免在测试里真的分配 50MB 内存
     */
    private record FakeMultipartFile(String name, long size) implements MultipartFile {

        @Override
        public String getName() {
            return "file";
        }

        @Override
        public String getOriginalFilename() {
            return name;
        }

        @Override
        public String getContentType() {
            return "application/octet-stream";
        }

        @Override
        public boolean isEmpty() {
            return size <= 0;
        }

        @Override
        public long getSize() {
            return size;
        }

        @Override
        public byte[] getBytes() {
            return new byte[0];
        }

        @Override
        public InputStream getInputStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public void transferTo(java.io.File dest) {
            throw new UnsupportedOperationException();
        }
    }
}
