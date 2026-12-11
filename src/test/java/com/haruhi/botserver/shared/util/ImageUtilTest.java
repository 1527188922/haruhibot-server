package com.haruhi.botserver.shared.util;

import cn.hutool.core.img.gif.AnimatedGifEncoder;
import cn.hutool.core.img.gif.GifDecoder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 图片处理工具测试：全部离线，不下载任何网络资源
 */
class ImageUtilTest {

    private static final Color MATTE = Color.WHITE;

    /**
     * 圆形裁剪的三条硬要求：
     * 1. 圆外透明、圆内不透明，且边缘必须有半透明过渡（没有过渡就说明是硬 clip，会出锯齿）；
     * 2. 边缘像素的颜色恒等于头像色，不能被任何底色稀释——否则叠到模板上就是一圈白边；
     * 3. 把圆形头像叠到纯黑底上，圆周带上不能出现比头像更亮的像素（亮环就是白边）。
     */
    @Test
    void circleCropKeepsSoftEdgeWithoutWhiteHalo() {
        BufferedImage source = solid(480, 480, new Color(255, 0, 0));
        BufferedImage circle = ImageUtil.circleCrop(source, 120);

        assertEquals(120, circle.getWidth());
        assertEquals(120, circle.getHeight());

        int transparent = 0;
        int opaque = 0;
        int soft = 0;
        for (int y = 0; y < circle.getHeight(); y++) {
            for (int x = 0; x < circle.getWidth(); x++) {
                int argb = circle.getRGB(x, y);
                int alpha = (argb >>> 24) & 0xFF;
                if (alpha == 0) {
                    transparent++;
                } else if (alpha == 255) {
                    opaque++;
                } else {
                    soft++;
                }
                if (alpha > 0) {
                    int r = (argb >> 16) & 0xFF;
                    int g = (argb >> 8) & 0xFF;
                    int b = argb & 0xFF;
                    assertTrue(r >= 250, "圆内出现被压暗的边：x=" + x + " y=" + y + " rgb=" + r + "," + g + "," + b);
                    assertTrue(Math.abs(g - b) <= 2, "边缘出现偏色：x=" + x + " y=" + y);
                }
            }
        }
        assertTrue(transparent > 0, "圆外应当透明");
        assertTrue(opaque > 0, "圆内应当不透明");
        assertTrue(soft > 0, "边缘必须存在半透明过渡带，否则就是硬 clip 的锯齿边");

        // 暗头像叠到黑底上，圆周带上不允许出现比头像更亮的像素
        BufferedImage dark = solid(480, 480, new Color(20, 22, 30));
        BufferedImage darkCircle = ImageUtil.circleCrop(dark, 120);
        BufferedImage onBlack = new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = onBlack.createGraphics();
        graphics.setColor(Color.BLACK);
        graphics.fillRect(0, 0, 120, 120);
        graphics.drawImage(darkCircle, 0, 0, null);
        graphics.dispose();
        for (int y = 0; y < 120; y++) {
            for (int x = 0; x < 120; x++) {
                double distance = Math.hypot(x + 0.5 - 60, y + 0.5 - 60);
                if (Math.abs(distance - 60) > 1.6) {
                    continue;
                }
                int rgb = onBlack.getRGB(x, y);
                int luminance = (((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF)) / 3;
                assertTrue(luminance <= 30, "圆周出现白边：x=" + x + " y=" + y + " 亮度=" + luminance);
            }
        }
    }

    /**
     * 90° 旋转应当是纯像素重排：尺寸不变、不放白边、像素与手工重排结果完全一致
     */
    @Test
    void rotate90IsExactPixelRemap() {
        int size = 8;
        BufferedImage source = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                source.setRGB(x, y, colorOf(x, y));
            }
        }

        BufferedImage rotated = ImageUtil.rotate(source, 90, MATTE);

        assertEquals(size, rotated.getWidth(), "90° 旋转不该改变正方形边长");
        assertEquals(size, rotated.getHeight());
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                // 旧实现（也是业务偏移表所依据的方向）是逆时针 90°：dst(x,y) = src(w-1-y, x)
                assertEquals(colorOf(size - 1 - y, x), rotated.getRGB(x, y),
                        "像素未按逆时针 90° 精确重排：x=" + x + " y=" + y);
            }
        }
    }

    /**
     * 0° 旋转返回副本，避免调用方后续绘制污染传入的图片
     */
    @Test
    void rotateZeroReturnsIndependentCopy() {
        BufferedImage source = solid(6, 6, Color.BLUE);
        BufferedImage copy = ImageUtil.rotate(source, 0, MATTE);

        assertFalse(copy == source, "应当返回副本而不是同一个实例");
        copy.setRGB(0, 0, Color.RED.getRGB());
        assertEquals(Color.BLUE.getRGB(), source.getRGB(0, 0), "修改副本不能影响源图");
    }

    /**
     * 合成后应保留帧数、逐帧延时，并把叠加图片画到指定坐标
     */
    @Test
    void composeGifWritesEveryFrameWithOwnDelay(@TempDir Path dir) throws IOException {
        Path template = dir.resolve("template.gif");
        writeGif(template, 30, 30, new int[]{50, 120, 90});
        Path out = dir.resolve("out.gif");

        BufferedImage overlay = solid(6, 6, new Color(0, 0, 255));
        Map<Integer, List<ImageUtil.Overlay>> plan =
                Map.of(0, List.of(new ImageUtil.Overlay(overlay, 5, 5)));

        ImageUtil.composeGif(template.toString(), out.toString(), plan, MATTE);

        GifDecoder decoder = new GifDecoder();
        try (FileInputStream in = new FileInputStream(out.toFile())) {
            assertEquals(0, decoder.read(in), "输出文件应当是可解码的 GIF");
        }
        assertEquals(3, decoder.getFrameCount());
        assertArrayEquals(new int[]{50, 120, 90}, new int[]{decoder.getDelay(0), decoder.getDelay(1), decoder.getDelay(2)},
                "每帧延时应当沿用模板，而不是全部用第 0 帧");

        int painted = decoder.getFrame(0).getRGB(6, 6);
        assertTrue(((painted >> 16) & 0xFF) < 40 && (painted & 0xFF) > 200,
                "叠加图片没有画到 (5,5) 处，实际 rgb=" + Integer.toHexString(painted));

        try (Stream<Path> files = Files.list(dir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "不应残留临时文件");
        }
    }

    /**
     * 模板缺失时不能留下半截输出文件或临时文件——否则会被当成有效缓存一直命中
     */
    @Test
    void composeGifLeavesNothingBehindWhenTemplateMissing(@TempDir Path dir) {
        Path out = dir.resolve("broken.gif");

        assertThrows(IOException.class, () ->
                ImageUtil.composeGif(dir.resolve("nope.gif").toString(), out.toString(), Map.of(), MATTE));

        assertFalse(Files.exists(out), "失败时不应生成输出文件");
        try (Stream<Path> files = Files.list(dir)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "失败时不应残留临时文件");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BufferedImage solid(int width, int height, Color color) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        return image;
    }

    private static int colorOf(int x, int y) {
        return 0xFF000000 | ((x * 30) << 16) | ((y * 30) << 8) | ((x + 1) * (y + 1));
    }

    private static void writeGif(Path path, int width, int height, int[] delays) throws IOException {
        BufferedImage base = solid(width, height, new Color(20, 20, 20));
        AnimatedGifEncoder encoder = new AnimatedGifEncoder();
        try (OutputStream out = Files.newOutputStream(path)) {
            encoder.start(out);
            encoder.setRepeat(0);
            for (int delay : delays) {
                encoder.setDelay(delay);
                encoder.addFrame(base);
            }
            encoder.finish();
        }
    }
}
