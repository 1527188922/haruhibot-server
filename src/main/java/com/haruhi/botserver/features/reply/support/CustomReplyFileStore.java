package com.haruhi.botserver.features.reply.support;

import com.haruhi.botserver.features.reply.model.CustomReplyTypeEnum;
import com.haruhi.botserver.infrastructure.web.MultipartLimits;
import com.haruhi.botserver.shared.util.FileUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 自定义回复的媒体文件存储
 * <p>
 * 文件落在程序目录下的 {@code customReply/<uuid><扩展名>}，库里只存相对路径
 * （{@code CustomReplySqlite.getAbsolutePath()} 会拼回绝对路径）。
 * <p>
 * 不再按消息类型分子目录：早期版本数据都是直接放在 customReply 下的，分子目录只会让线上文件需要迁移，
 * 而类型在库里已经有 {@code cq_type} 字段，靠目录区分没有收益。
 * <p>
 * 文件名用 uuid、不保留原名：{@code getFile()} 是把绝对路径直接拼成 {@code file:///...} 传给 onebot，
 * 没有做 URI 编码，中文和空格容易在传输时出问题，用 ASCII 文件名从根上避免。
 */
@Slf4j
@Component
public class CustomReplyFileStore {

    /**
     * 各消息类型允许的扩展名（小写，不含点）。text 不需要文件，这里不出现
     */
    private static final Map<CustomReplyTypeEnum, Set<String>> EXTENSIONS = Map.of(
            CustomReplyTypeEnum.image, Set.of("jpg", "jpeg", "png", "gif", "webp", "bmp"),
            CustomReplyTypeEnum.record, Set.of("amr", "silk", "mp3", "wav", "ogg", "m4a", "flac"),
            CustomReplyTypeEnum.video, Set.of("mp4", "flv", "mov", "mkv", "webm"));

    /**
     * 孤儿文件清理时忽略最近这段时间内创建的文件：刚上传但库还没写完（或写失败正在补偿）的文件不能删
     */
    private static final long ORPHAN_EXPIRE_MILLIS = 24L * 60 * 60 * 1000;

    /**
     * 支持上传的类型及其扩展名，供管理端展示/校验（避免前端再写一份）
     */
    public Map<CustomReplyTypeEnum, Set<String>> supportedExtensions() {
        Map<CustomReplyTypeEnum, Set<String>> ordered = new LinkedHashMap<>();
        for (CustomReplyTypeEnum type : CustomReplyTypeEnum.values()) {
            Set<String> extensions = EXTENSIONS.get(type);
            if (extensions != null) {
                ordered.put(type, extensions.stream().sorted().collect(Collectors.toCollection(LinkedHashSet::new)));
            }
        }
        return ordered;
    }

    /**
     * 上传前的校验：空文件、扩展名不在白名单。
     * <p>
     * 体积不在这里校验：超过容器上限的请求在解析阶段就被拒了（见
     * {@code UndertowMultipartConfig}），根本到不了这里。
     *
     * @return 校验失败的提示；通过返回 null
     */
    public String validate(CustomReplyTypeEnum type, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return "上传的文件是空的";
        }
        Set<String> allowed = EXTENSIONS.get(type);
        String extension = extensionOf(file.getOriginalFilename());
        if (allowed == null || !allowed.contains(extension)) {
            return type.getDesc() + "只支持 " + String.join("/", sorted(allowed)) + " 格式";
        }
        return null;
    }

    /**
     * 落盘
     *
     * @return 相对 customReply 目录的路径，分隔符固定用 {@code /}（换平台也不会变）
     */
    public String store(CustomReplyTypeEnum type, MultipartFile file) throws IOException {
        String extension = extensionOf(file.getOriginalFilename());
        String relativePath = UUID.randomUUID().toString().replace("-", "") + "." + extension;
        Path target = Path.of(FileUtil.getCustomReplyDir(), relativePath);
        Files.createDirectories(target.getParent());
        file.transferTo(target);
        log.info("自定义回复文件已保存：{}（{}）", target, MultipartLimits.readable(file.getSize()));
        return relativePath;
    }

    /**
     * 删除已落盘的文件（失败只记日志：文件残留不影响功能，孤儿清理会兜底）
     *
     * @param relativePath 相对 customReply 的路径，空值忽略
     */
    public void deleteQuietly(String relativePath) {
        if (StringUtils.isBlank(relativePath)) {
            return;
        }
        Path path = Path.of(FileUtil.getCustomReplyDir(), relativePath);
        try {
            if (Files.deleteIfExists(path)) {
                log.info("已删除自定义回复文件：{}", path);
            }
        } catch (Exception e) {
            log.warn("删除自定义回复文件失败：{}", path, e);
        }
    }

    /**
     * 清理没有被任何记录引用的文件。
     * <p>
     * 删除是有风险的操作，所以只处理"扩展名在白名单里 + 超过 24 小时未被引用"的文件，
     * 上传目录里其他东西（比如用户手动放进去的说明文档）不会被误删。
     */
    public CleanupResult cleanupOrphans(Collection<String> referencedRelativePaths) {
        Path root = Path.of(FileUtil.getCustomReplyDir());
        if (!Files.isDirectory(root)) {
            return new CleanupResult(0, 0, List.of());
        }
        Set<String> referenced = referencedRelativePaths == null ? Set.of()
                : referencedRelativePaths.stream()
                .filter(StringUtils::isNotBlank)
                .map(CustomReplyFileStore::normalize)
                .collect(Collectors.toSet());
        Set<String> allExtensions = EXTENSIONS.values().stream()
                .flatMap(Set::stream)
                .collect(Collectors.toSet());

        long expireBefore = System.currentTimeMillis() - ORPHAN_EXPIRE_MILLIS;
        int deleted = 0;
        long freedBytes = 0;
        List<String> deletedFiles = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path path : files.filter(Files::isRegularFile).toList()) {
                String relativePath = normalize(root.relativize(path).toString());
                if (referenced.contains(relativePath)) {
                    continue;
                }
                if (!allExtensions.contains(extensionOf(path.getFileName().toString()))) {
                    continue;
                }
                if (Files.getLastModifiedTime(path).toMillis() > expireBefore) {
                    continue;
                }
                long size = Files.size(path);
                Files.delete(path);
                deleted++;
                freedBytes += size;
                if (deletedFiles.size() < 50) {
                    deletedFiles.add(relativePath);
                }
            }
        } catch (Exception e) {
            log.error("清理自定义回复孤儿文件异常：{}", e.getMessage(), e);
        }
        return new CleanupResult(deleted, freedBytes, deletedFiles);
    }

    /**
     * 相对路径绝对化（给需要读文件的地方用，实体里已有同名逻辑，这里只给清理/校验用）
     */
    public File toFile(String relativePath) {
        return StringUtils.isBlank(relativePath) ? null : new File(FileUtil.getCustomReplyDir(), relativePath);
    }

    private static String extensionOf(String fileName) {
        if (StringUtils.isBlank(fileName)) {
            return "";
        }
        int index = fileName.lastIndexOf('.');
        if (index < 0 || index == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(index + 1).toLowerCase(Locale.ROOT);
    }

    private static List<String> sorted(Set<String> values) {
        return values == null ? List.of() : values.stream().sorted().toList();
    }

    private static String normalize(String relativePath) {
        return relativePath.replace('\\', '/');
    }

    /**
     * @param deleted      删除的文件数
     * @param freedBytes   释放的字节数
     * @param deletedFiles 删除的文件（最多 50 条，仅用于回显）
     */
    public record CleanupResult(int deleted, long freedBytes, List<String> deletedFiles) {
    }
}
