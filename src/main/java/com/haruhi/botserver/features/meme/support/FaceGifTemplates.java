package com.haruhi.botserver.features.meme.support;

import com.haruhi.botserver.infrastructure.concurrent.KeyedLock;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.ImageUtil;
import com.haruhi.botserver.shared.util.LockKeys;
import lombok.extern.slf4j.Slf4j;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * huaq / jump 表情的模板参数与生成入口。
 * <p>
 * 槽位表是这类表情的业务数据（每帧头像该贴在哪里、多大多大），属于本功能私有，
 * 所以放在 meme 包里而不是 {@code shared}；通用的像素操作在
 * {@link ImageUtil}。
 * <p>
 * 生成流程按“先高分辨率、后一次降采样”组织：
 * 下载 4 倍尺寸头像 → 需要时在 4 倍尺寸上旋转 → 圆形裁剪时一次性降采样到最终尺寸。
 * 旧实现是“缩到 120/112/40 → 旋转 → 裁圆”，三次重采样叠加，边缘锯齿就是从这来的。
 */
@Slf4j
public final class FaceGifTemplates {

    /**
     * GIF 编码器压平 alpha 用的底色（模板的透明区域最终会被铺成这个颜色）。
     * <p>
     * 注意：它只作用于“模板没有内容的地方”，<b>不要再拿它去预铺圆形头像的画布</b>——
     * 那样会把头像圆边稀释成一圈白边。圆边靠 alpha 过渡，与模板背景在叠加时自然混合。
     */
    public static final Color AVATAR_MATTE = Color.WHITE;

    private static final String HUAQ_PREFIX = "huaq_";

    private static final String JUMP_PREFIX = "jump_";

    /**
     * huaQ 每帧两个头像槽位：外层是帧序号，内层是 {左上角 x, 左上角 y}；
     * 第一个是发起人（120px，不旋转），第二个是被撅的人（112px，逆时针 90°）。
     */
    private static final int[][][] HUAQ_SLOTS = {
            {{117, -7}, {3, 176}},
            {{110, 4}, {13, 173}},
            {{132, -9}, {7, 159}},
    };

    /**
     * jump 每帧一个头像槽位（40px），下标是帧序号
     */
    private static final int[][] JUMP_SLOTS = {
            {15, 49}, {13, 42}, {15, 23}, {14, 4},
            {16, -4}, {16, -5}, {15, 3}, {15, 31},
    };

    private static final int HUAQ_MAIN_SIZE = 120;

    /**
     * 模板里挖的透明孔与这里给的尺寸是配套的：孔半径 = 头像半径 + 0.5px。
     * <p>
     * 孔大了会在头像与身体之间留一圈空白（透明区域最终被编码成白色，看起来就是白圈）；
     * 孔小了会残留模板里原本烘焙的头像边缘。改动下面的尺寸或槽位坐标时，
     * 必须用 `.workbuddy/tmp/face2/CutTight.java` 一类的脚本从原始模板重新挖孔，
     * 不能只改数字。当前模板的孔：120 → r=60.5、112 → r=56.5、40 → r=20.5。
     */
    private static final int HUAQ_OTHER_SIZE = 112;

    private static final double HUAQ_OTHER_ROTATE = 90;

    private static final int JUMP_AVATAR_SIZE = 40;

    private FaceGifTemplates() {
    }

    /**
     * 取 huaQ 表情文件，缓存没有就生成。
     * <p>
     * 同一 “发起人_被撅人” 组合可能被两条消息同时触发，这里用 key 锁串行化并在拿到锁后重新判重，
     * 避免两个线程同时往一个文件里写、最后留下半截 GIF 被当成有效缓存。
     */
    public static File ensureHuaQ(long userId, long atQQ) throws IOException {
        String fileName = HUAQ_PREFIX + userId + "_" + atQQ + ".gif";
        Path target = Paths.get(FileUtil.getFaceDir(), fileName);
        if (Files.exists(target)) {
            return target.toFile();
        }
        try (KeyedLock.Handle ignored = KeyedLock.acquire(LockKeys.of("meme:face", fileName))) {
            if (Files.exists(target)) {
                return target.toFile();
            }
            log.info("不存在该表情，开始生成：{}", fileName);
            BufferedImage main = ImageUtil.roundAvatar(userId, HUAQ_MAIN_SIZE, 0, AVATAR_MATTE);
            BufferedImage other = ImageUtil.roundAvatar(atQQ, HUAQ_OTHER_SIZE, HUAQ_OTHER_ROTATE, AVATAR_MATTE);
            Map<Integer, List<ImageUtil.Overlay>> plan = new HashMap<>();
            for (int i = 0; i < HUAQ_SLOTS.length; i++) {
                plan.put(i, List.of(
                        new ImageUtil.Overlay(main, HUAQ_SLOTS[i][0][0], HUAQ_SLOTS[i][0][1]),
                        new ImageUtil.Overlay(other, HUAQ_SLOTS[i][1][0], HUAQ_SLOTS[i][1][1])));
            }
            ImageUtil.composeGif(FileUtil.getHuaQFace(), target.toString(), plan, AVATAR_MATTE);
            return target.toFile();
        }
    }

    /**
     * 取 jump 表情文件，缓存没有就生成
     */
    public static File ensureJump(long atQQ) throws IOException {
        String fileName = JUMP_PREFIX + atQQ + ".gif";
        Path target = Paths.get(FileUtil.getFaceDir(), fileName);
        if (Files.exists(target)) {
            return target.toFile();
        }
        try (KeyedLock.Handle ignored = KeyedLock.acquire(LockKeys.of("meme:face", fileName))) {
            if (Files.exists(target)) {
                return target.toFile();
            }
            log.info("不存在该表情，开始生成：{}", fileName);
            BufferedImage avatar = ImageUtil.roundAvatar(atQQ, JUMP_AVATAR_SIZE, 0, AVATAR_MATTE);
            Map<Integer, List<ImageUtil.Overlay>> plan = new HashMap<>();
            for (int i = 0; i < JUMP_SLOTS.length; i++) {
                plan.put(i, List.of(new ImageUtil.Overlay(avatar, JUMP_SLOTS[i][0], JUMP_SLOTS[i][1])));
            }
            ImageUtil.composeGif(FileUtil.getJumpFace(), target.toString(), plan, AVATAR_MATTE);
            return target.toFile();
        }
    }

    /**
     * 清掉所有生成出来的表情缓存，模板文件保留
     */
    public static void clearAll() {
        clearGenerated(HUAQ_PREFIX, FileUtil.FILE_NAME_HUAQ_TEMPLATE);
        clearGenerated(JUMP_PREFIX, FileUtil.FILE_NAME_JUMP_TEMPLATE);
    }

    private static void clearGenerated(String prefix, String templateName) {
        File[] files = new File(FileUtil.getFaceDir())
                .listFiles((dir, name) -> !templateName.equals(name) && name.startsWith(prefix));
        if (files == null || files.length == 0) {
            return;
        }
        for (File file : files) {
            if (file.delete()) {
                log.info("删除表情缓存：{}", file.getAbsolutePath());
            } else {
                log.error("删除表情缓存失败：{}", file.getAbsolutePath());
            }
        }
    }

    public static void main(String[] args) {
        try {
            File file = ensureHuaQ(1527188922L, 1527188922L);
            File file1 = ensureJump(1527188922L);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}
