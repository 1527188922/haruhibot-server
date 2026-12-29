package com.haruhi.botserver.shared.util;

import cn.hutool.core.img.gif.AnimatedGifEncoder;
import cn.hutool.core.img.gif.GifDecoder;
import cn.hutool.core.text.StrFormatter;
import net.coobird.thumbnailator.Thumbnails;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * 图片处理工具：头像地址、圆形头像、旋转、下载头像、GIF 逐帧合成。
 * <p>
 * 两条贯穿全类的约定：
 * <ol>
 *     <li><b>所有重采样只在高分辨率上做，最后一次性降采样。</b>
 *     先缩到目标尺寸再旋转/裁剪，会让每一步都引入一次混叠，误差逐级叠加；</li>
 *     <li><b>圆边只能靠 alpha，不能靠“预铺底色”。</b>
 *     曾经为了让 GIF 编码不受半透明影响，先在画布上铺一层白色再把头像裁圆画上去，
 *     结果圆边像素被白色预先稀释、又叠加一层 alpha 遮罩——双重软化，
 *     叠到模板上就是一圈比头像和背景都亮的白边。正确做法是保持直通 alpha：
 *     圆边像素的颜色始终是头像自身的颜色，只有 alpha 在变，
 *     由真正叠上去的那一刻与模板背景混合，软边才不会带错色。</li>
 * </ol>
 * 无状态静态工具，不注册到 Spring 容器。
 */
public final class ImageUtil {

    /**
     * 超采样倍数：圆形裁剪与旋转前先放大 {@code size * SUPERSAMPLE} 再做，
     * 抗锯齿阶梯被摊薄到 1/SUPERSAMPLE 像素，降采样时被平均掉。
     */
    private static final int SUPERSAMPLE = 4;

    private static final Duration AVATAR_READ_TIMEOUT = Duration.ofSeconds(8);

    private static final int COPY_BUFFER_SIZE = 8 * 1024;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * PNG 固定结尾的 IEND 块（长度 0 + "IEND" + CRC）
     */
    private static final byte[] PNG_IEND = {
            0x00, 0x00, 0x00, 0x00, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82
    };

    private ImageUtil() {
    }

    /**
     * 一帧上要叠加的图片及其左上角坐标
     */
    public record Overlay(BufferedImage image, int x, int y) {
    }

    /**
     * 下载头像并做成指定尺寸的圆形头像；需要旋转时在超采样尺寸上旋转。
     *
     * @param qq      QQ 号
     * @param size    最终正方形边长
     * @param theta   旋转角度，正数表示逆时针（与旧实现方向一致）；0 表示不旋转
     * @param matte   仅用于旋转后空白角落的填充色（90° 倍数时不会产生空白，可传 {@code null}）
     */
    public static BufferedImage roundAvatar(long qq, int size, double theta, Color matte) throws IOException {
        BufferedImage hires = fetchAvatar(qq, size * SUPERSAMPLE);
        if (normalizeDegrees(theta) != 0) {
            hires = rotate(hires, theta, matte);
        }
        return circleCrop(hires, size);
    }

    /**
     * 下载指定 URL 的头像并裁成指定尺寸的圆形头像（不旋转）
     *
     * @param url  头像地址，可来自 {@link #getAvatarUrl(Long, boolean)} 或 {@link #getGroupAvatarUrl(Long, boolean)}
     * @param size 最终正方形边长
     */
    public static BufferedImage roundAvatarByUrl(String url, int size) throws IOException {
        return circleCrop(fetchImage(url, size * SUPERSAMPLE), size);
    }

    /**
     * 下载 QQ 头像并缩放到精确的 {@code size × size}（不保持宽高比）。
     * <p>
     * 旧实现直接用 {@code ImageIO.read(new URL(...))}：连接不关闭、无超时，
     * 而且 {@code Thumbnails.size()} 默认保持宽高比，非正方形头像会让后续圆形直径对不上偏移表。
     */
    public static BufferedImage fetchAvatar(long qq, int size) throws IOException {
        return fetchImage(getAvatarUrl(qq, true), size);
    }

    /**
     * 按图片 URL 下载并缩放到精确的 {@code size × size}（不保持宽高比）
     */
    public static BufferedImage fetchImage(String url, int size) throws IOException {
        BufferedImage raw;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(AVATAR_READ_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<byte[]> response = HttpClientUtil.sendByteArray(request);
            byte[] body = response.body();
            if (response.statusCode() != 200 || body == null || body.length == 0) {
                throw new IOException("头像下载失败 status=" + response.statusCode() + " url=" + url);
            }
            try (InputStream in = new ByteArrayInputStream(body)) {
                raw = ImageIO.read(in);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("头像下载被中断 url=" + url, e);
        }
        if (raw == null) {
            throw new IOException("头像解码失败，格式不支持 url=" + url);
        }
        return scale(raw, size);
    }

    /**
     * 高斯模糊：横向、纵向各做一次一维高斯卷积（可分离卷积），边缘按最近边缘像素复制。
     * <p>
     * 输出统一为不透明 RGB 图片，带透明通道的源图先铺白底再模糊。
     *
     * @param src   源图
     * @param sigma 高斯核标准差（单位像素），越大越模糊；小于等于 0 时仅做 RGB 转换
     */
    public static BufferedImage gaussianBlur(BufferedImage src, double sigma) {
        if (src == null) {
            throw new IllegalArgumentException("源图不能为空");
        }
        BufferedImage source = toOpaqueRgb(src);
        if (sigma <= 0) {
            return source;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        int radius = Math.max(1, (int) Math.ceil(sigma * 3));
        double[] kernel = new double[radius * 2 + 1];
        double sum = 0;
        for (int i = -radius; i <= radius; i++) {
            double weight = Math.exp(-(i * (double) i) / (2 * sigma * sigma));
            kernel[i + radius] = weight;
            sum += weight;
        }
        for (int i = 0; i < kernel.length; i++) {
            kernel[i] /= sum;
        }

        int[] pixels = source.getRGB(0, 0, width, height, null, 0, width);
        int[] temp = new int[width * height];
        blurHorizontal(pixels, temp, width, height, kernel, radius);
        blurVertical(temp, pixels, width, height, kernel, radius);

        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        result.setRGB(0, 0, width, height, pixels, 0, width);
        return result;
    }

    private static BufferedImage toOpaqueRgb(BufferedImage src) {
        if (src.getType() == BufferedImage.TYPE_INT_RGB) {
            return src;
        }
        BufferedImage rgb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = newGraphics(rgb);
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
        graphics.drawImage(src, 0, 0, null);
        graphics.dispose();
        return rgb;
    }

    private static void blurHorizontal(int[] src, int[] dst, int width, int height, double[] kernel, int radius) {
        int[] padded = new int[width + radius * 2];
        for (int y = 0; y < height; y++) {
            int row = y * width;
            System.arraycopy(src, row, padded, radius, width);
            int left = src[row];
            for (int i = 0; i < radius; i++) {
                padded[i] = left;
            }
            int right = src[row + width - 1];
            for (int i = radius + width; i < padded.length; i++) {
                padded[i] = right;
            }
            for (int x = 0; x < width; x++) {
                double r = 0;
                double g = 0;
                double b = 0;
                for (int k = 0; k < kernel.length; k++) {
                    int pixel = padded[x + k];
                    double weight = kernel[k];
                    r += ((pixel >> 16) & 0xFF) * weight;
                    g += ((pixel >> 8) & 0xFF) * weight;
                    b += (pixel & 0xFF) * weight;
                }
                dst[row + x] = (clampColor(r) << 16) | (clampColor(g) << 8) | clampColor(b);
            }
        }
    }

    private static void blurVertical(int[] src, int[] dst, int width, int height, double[] kernel, int radius) {
        int[] padded = new int[height + radius * 2];
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                padded[radius + y] = src[y * width + x];
            }
            int top = src[x];
            for (int i = 0; i < radius; i++) {
                padded[i] = top;
            }
            int bottom = src[(height - 1) * width + x];
            for (int i = radius + height; i < padded.length; i++) {
                padded[i] = bottom;
            }
            for (int y = 0; y < height; y++) {
                double r = 0;
                double g = 0;
                double b = 0;
                for (int k = 0; k < kernel.length; k++) {
                    int pixel = padded[y + k];
                    double weight = kernel[k];
                    r += ((pixel >> 16) & 0xFF) * weight;
                    g += ((pixel >> 8) & 0xFF) * weight;
                    b += (pixel & 0xFF) * weight;
                }
                dst[y * width + x] = (clampColor(r) << 16) | (clampColor(g) << 8) | clampColor(b);
            }
        }
    }

    private static int clampColor(double value) {
        int result = (int) (value + 0.5);
        if (result < 0) {
            return 0;
        }
        return Math.min(result, 255);
    }

    /**
     * QQ 头像地址
     *
     * @param qq     QQ 号
     * @param origin true 取原图（s=0），false 取 100 尺寸头像
     */
    public static String getAvatarUrl(Long qq, boolean origin) {
        String s = String.valueOf(qq);
        return origin ? MessageFormat.format("https://q1.qlogo.cn/g?b=qq&nk={0}&s=0", s)
                : MessageFormat.format("https://q2.qlogo.cn/headimg_dl?dst_uin={0}&spec=100", s);
    }

    /**
     * QQ 群头像地址
     *
     * @param groupId 群号
     * @param origin  true 取原图（0），false 取 100 尺寸头像
     */
    public static String getGroupAvatarUrl(Long groupId, boolean origin) {
        String s = String.valueOf(groupId);
        return origin ? StrFormatter.format("https://p.qlogo.cn/gh/{}/{}/0", s, s)
                : StrFormatter.format("https://p.qlogo.cn/gh/{}/{}/100", s, s);
    }

    /**
     * 裁成圆形：圆内是头像本体、圆外完全透明，边缘只有 alpha 过渡、颜色不变。
     * <p>
     * 两个关键点：
     * <ul>
     *     <li><b>不能用 {@code setClip(Shape)} 指望抗锯齿</b>——Java2D 的形状裁剪是硬掩码，
     *     {@code RenderingHints} 对 clip 不起作用。这里把头像画在 {@code size * SUPERSAMPLE}
     *     的画布上再一次性降采样，4 倍过采样把阶梯摊成 1/4 像素的覆盖率，降采样时平均成软过渡；</li>
     *     <li><b>画布不要预先铺底色</b>。铺了底色，圆边像素就成了“头像与底色的混合”，
     *     叠到实际背景上会多出一层不存在的亮色，表现就是头像周围一圈白边。
     *     这里画布保持透明，圆边像素的颜色恒等于头像自身的颜色，只由 alpha 决定覆盖程度，
     *     最终与模板背景混合时才是正确的边缘颜色。</li>
     * </ul>
     *
     * @param src  任意尺寸的方图，最好是 {@code size * SUPERSAMPLE} 左右
     * @param size 输出边长
     */
    public static BufferedImage circleCrop(BufferedImage src, int size) {
        if (src == null) {
            throw new IllegalArgumentException("源图不能为空");
        }
        if (size <= 0) {
            throw new IllegalArgumentException("尺寸必须大于 0：" + size);
        }
        int hiresSide = size * SUPERSAMPLE;

        // 透明画布 + 硬裁圆：此时圆边是硬阶梯，但阶梯宽度不足 1/SUPERSAMPLE 像素，
        // 降采样会把每个输出像素覆盖到的 4×4 子像素平均掉，得到真实的 alpha 覆盖率。
        BufferedImage hires = new BufferedImage(hiresSide, hiresSide, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = newGraphics(hires);
        g.setClip(new Ellipse2D.Double(0, 0, hiresSide, hiresSide));
        g.drawImage(src, 0, 0, hiresSide, hiresSide, null);
        g.dispose();

        return scale(hires, size);
    }

    /**
     * 任意角度旋转，画布随旋转后的外接矩形变化，空白处填 {@code matte}（为 {@code null} 时留透明）。
     * <p>
     * 旧实现用逐像素逆映射（{@code acos/asin} + {@code getRGB/setRGB}）：
     * 120×120 就要算上万次三角函数、近三万次单像素访问，而且本质是最近邻采样，
     * 边缘必然锯齿；{@code (int)(xCoords[3] - xCoords[0])} 的截断还会让 90° 旋转少 1 像素、补出白边。
     *
     * @param theta 旋转角度，正数表示逆时针
     */
    public static BufferedImage rotate(BufferedImage src, double theta, Color matte) {
        if (src == null) {
            throw new IllegalArgumentException("源图不能为空");
        }
        double degrees = normalizeDegrees(theta);
        if (degrees == 0) {
            return copyOf(src);
        }
        int width = src.getWidth();
        int height = src.getHeight();

        // 屏幕坐标 y 向下，AffineTransform 的正角度是顺时针，取负号才能和旧实现的方向一致
        AffineTransform rotation = AffineTransform.getRotateInstance(
                -Math.toRadians(degrees), width / 2.0, height / 2.0);
        Rectangle2D bounds = rotation.createTransformedShape(new Rectangle(0, 0, width, height)).getBounds2D();
        int targetWidth = Math.max(1, (int) Math.ceil(bounds.getWidth() - 1e-6));
        int targetHeight = Math.max(1, (int) Math.ceil(bounds.getHeight() - 1e-6));
        rotation.preConcatenate(AffineTransform.getTranslateInstance(-bounds.getX(), -bounds.getY()));

        // 90 的整数倍是纯像素重排，用最近邻保证零损失；其它角度才需要插值
        boolean rightAngle = Math.abs(degrees % 90) < 1e-9;
        RenderingHints hints = new RenderingHints(RenderingHints.KEY_INTERPOLATION,
                rightAngle ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                        : RenderingHints.VALUE_INTERPOLATION_BICUBIC);

        BufferedImage result = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        if (matte != null) {
            // 只有非 90° 倍数才会留出空白角落，而空白位于圆的外接区域之外，填色不影响圆边颜色
            Graphics2D graphics = result.createGraphics();
            graphics.setColor(matte);
            graphics.fillRect(0, 0, targetWidth, targetHeight);
            graphics.dispose();
        }
        new AffineTransformOp(rotation, hints).filter(src, result);
        return result;
    }

    /**
     * 把模板 GIF 逐帧合成后写到 {@code outPath}，编码完成后原子替换目标文件。
     * <p>
     * 调用方无需关心解码/编码细节。这里的三个修正：
     * <ul>
     *     <li>不再把帧画到它自己的 Graphics2D 上：SrcOver 自合成会把半透明像素算成
     *     {@code α' = 2α - α²}，等于把模板自带的抗锯齿软边“画硬”一次；</li>
     *     <li>逐帧写回 {@code getDelay(i)}，旧实现只取第 0 帧延时，整段节奏是错的；</li>
     *     <li>显式 {@code setBackground}/{@code setDispose}/{@code setQuality}，
     *     旧实现全用默认值，压平色与残影行为都不受控。</li>
     * </ul>
     *
     * @param templateGifPath 模板 GIF 路径
     * @param outPath         输出路径
     * @param overlaysByFrame 帧序号 → 该帧要叠加的图片；没登记的帧原样输出
     * @param matte           编码器压平 alpha 用的底色
     */
    public static void composeGif(String templateGifPath, String outPath,
                                  Map<Integer, List<Overlay>> overlaysByFrame, Color matte) throws IOException {
        Path target = Paths.get(outPath).toAbsolutePath();
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = Files.createTempFile(parent, ".face-", ".tmp");
        try {
            List<BufferedImage> frames = new ArrayList<>();
            int[] delays;
            try (InputStream in = Files.newInputStream(Paths.get(templateGifPath))) {
                GifDecoder decoder = new GifDecoder();
                if (decoder.read(in) != 0) {
                    throw new IOException("GIF 模板解码失败：" + templateGifPath);
                }
                int count = decoder.getFrameCount();
                if (count <= 0) {
                    throw new IOException("GIF 模板没有帧：" + templateGifPath);
                }
                delays = new int[count];
                for (int i = 0; i < count; i++) {
                    BufferedImage frame = copyOf(decoder.getFrame(i));
                    List<Overlay> overlays = overlaysByFrame == null ? null : overlaysByFrame.get(i);
                    if (overlays != null && !overlays.isEmpty()) {
                        Graphics2D graphics = newGraphics(frame);
                        for (Overlay overlay : overlays) {
                            graphics.drawImage(overlay.image(), overlay.x(), overlay.y(), null);
                        }
                        graphics.dispose();
                    }
                    frames.add(frame);
                    delays[i] = Math.max(1, decoder.getDelay(i));
                }
            }

            try (OutputStream out = Files.newOutputStream(temp,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                AnimatedGifEncoder encoder = new AnimatedGifEncoder();
                encoder.setBackground(matte);
                encoder.setDispose(1);
                encoder.setQuality(10);
                encoder.setRepeat(0);
                if (!encoder.start(out)) {
                    throw new IOException("GIF 编码器启动失败：" + outPath);
                }
                for (int i = 0; i < frames.size(); i++) {
                    encoder.setDelay(delays[i]);
                    encoder.addFrame(frames.get(i));
                }
                encoder.finish();
            }

            if (Files.size(temp) <= 0) {
                throw new IOException("GIF 输出为空：" + outPath);
            }
            moveAtomic(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * 统一创建 Graphics2D 并打开全部渲染提示。旧代码从未设置过这些，
     * 默认是最近邻插值 + 无抗锯齿。
     */
    private static Graphics2D newGraphics(BufferedImage image) {
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        graphics.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION,
                RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        graphics.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return graphics;
    }

    private static BufferedImage scale(BufferedImage src, int size) {
        try {
            return Thumbnails.of(src).forceSize(size, size).asBufferedImage();
        } catch (IOException e) {
            throw new IllegalStateException("图片缩放失败，size=" + size, e);
        }
    }

    /**
     * 用 {@link AlphaComposite#Src} 拷贝，避免 SrcOver 把半透明像素的 alpha 叠加放大
     */
    private static BufferedImage copyOf(BufferedImage src) {
        if (src == null) {
            throw new IllegalArgumentException("源图不能为空");
        }
        BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        graphics.setComposite(AlphaComposite.Src);
        graphics.drawImage(src, 0, 0, null);
        graphics.dispose();
        return copy;
    }

    private static double normalizeDegrees(double theta) {
        double degrees = theta % 360;
        if (degrees < 0) {
            degrees += 360;
        }
        return degrees;
    }

    /**
     * 图片改哈希（防平台吞图）：在文件里插入随机元数据段，不改画面、不重编码。
     * <p>
     * 全程流式读写，内存占用与图片大小无关（固定缓冲）；按文件魔数识别格式：
     * <ul>
     *     <li>GIF：在结束符 0x3B 前插入 Comment Extension 块，文件头统一为 GIF89a；</li>
     *     <li>PNG：在 IEND 前插入 tEXt chunk（Nonce 字段）；</li>
     *     <li>JPEG：在 SOI 后插入 COM 注释段；</li>
     *     <li>其他格式（如 WebP）不处理，返回 false。</li>
     * </ul>
     * 结果写到 {@code target}（{@code source} 保持不变），写临时文件后原子替换。
     *
     * @return true 已生成改哈希后的文件；false 格式不支持或文件结构不符合预期（未写 target）
     */
    public static boolean randomizeImageFile(Path source, Path target) throws IOException {
        if (source == null || target == null) {
            throw new IllegalArgumentException("源文件和目标文件不能为空");
        }
        byte[] head = readHead(source, 12);
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = Files.createTempFile(parent, ".xparse-", ".tmp");
        try {
            boolean success;
            if (isGif(head)) {
                success = randomizeGif(source, temp);
            } else if (isPng(head)) {
                success = randomizePng(source, temp);
            } else if (isJpeg(head)) {
                success = randomizeJpeg(source, temp);
            } else {
                return false;
            }
            if (!success || Files.size(temp) <= 0) {
                return false;
            }
            moveAtomic(temp, target);
            return true;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * GIF：结束符 0x3B 前插 Comment Extension（0x21 0xFE 长度 数据 0x00），保留原帧不重解码
     */
    private static boolean randomizeGif(Path source, Path temp) throws IOException {
        long endPos = findLastNonZeroByte(source);
        if (endPos < 6) {
            return false;
        }
        // 结束符必须是 0x3B，否则不是完整的 GIF
        try (RandomAccessFile raf = new RandomAccessFile(source.toFile(), "r")) {
            raf.seek(endPos);
            if (raf.read() != 0x3B) {
                return false;
            }
        }
        byte[] hex = randomHex().getBytes(StandardCharsets.US_ASCII);
        try (InputStream in = new BufferedInputStream(Files.newInputStream(source));
             OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp,
                     StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING))) {
            // 跳过原 6 字节文件头，统一写 GIF89a（兼容老图）
            in.skipNBytes(6);
            out.write("GIF89a".getBytes(StandardCharsets.US_ASCII));
            copyBytes(in, out, endPos - 6, new byte[COPY_BUFFER_SIZE]);
            out.write(0x21);
            out.write(0xFE);
            out.write(hex.length);
            out.write(hex);
            out.write(0x00);
            out.write(0x3B);
        }
        return true;
    }

    /**
     * PNG：在 IEND 前插 tEXt chunk（key=Nonce），CRC 只算 type+data，不触碰图像数据
     */
    private static boolean randomizePng(Path source, Path temp) throws IOException {
        long length = Files.size(source);
        if (length < PNG_IEND.length + 8) {
            return false;
        }
        byte[] tail = new byte[PNG_IEND.length];
        try (RandomAccessFile raf = new RandomAccessFile(source.toFile(), "r")) {
            raf.seek(length - tail.length);
            raf.readFully(tail);
        }
        if (!Arrays.equals(tail, PNG_IEND)) {
            return false;
        }
        byte[] chunk = buildPngTextChunk();
        try (InputStream in = new BufferedInputStream(Files.newInputStream(source));
             OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp,
                     StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING))) {
            copyBytes(in, out, length - tail.length, new byte[COPY_BUFFER_SIZE]);
            out.write(chunk);
            out.write(tail);
        }
        return true;
    }

    private static byte[] buildPngTextChunk() {
        byte[] keyword = "Nonce".getBytes(StandardCharsets.ISO_8859_1);
        byte[] value = randomHex().getBytes(StandardCharsets.US_ASCII);
        byte[] data = new byte[keyword.length + 1 + value.length];
        System.arraycopy(keyword, 0, data, 0, keyword.length);
        data[keyword.length] = 0;
        System.arraycopy(value, 0, data, keyword.length + 1, value.length);
        CRC32 crc = new CRC32();
        crc.update("tEXt".getBytes(StandardCharsets.ISO_8859_1));
        crc.update(data);
        ByteBuffer buffer = ByteBuffer.allocate(4 + 4 + data.length + 4);
        buffer.putInt(data.length);
        buffer.put("tEXt".getBytes(StandardCharsets.ISO_8859_1));
        buffer.put(data);
        buffer.putInt((int) crc.getValue());
        return buffer.array();
    }

    /**
     * JPEG：SOI 后插 COM 注释段（FF FE + 长度 + 注释内容）
     */
    private static boolean randomizeJpeg(Path source, Path temp) throws IOException {
        byte[] comment = ("Nonce=" + randomHex()).getBytes(StandardCharsets.US_ASCII);
        try (InputStream in = new BufferedInputStream(Files.newInputStream(source));
             OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp,
                     StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING))) {
            byte[] soi = new byte[2];
            if (in.readNBytes(soi, 0, 2) < 2) {
                return false;
            }
            out.write(0xFF);
            out.write(0xD8);
            out.write(0xFF);
            out.write(0xFE);
            int segmentLength = comment.length + 2;
            out.write((segmentLength >>> 8) & 0xFF);
            out.write(segmentLength & 0xFF);
            out.write(comment);
            in.transferTo(out);
        }
        return true;
    }

    private static String randomHex() {
        byte[] bytes = new byte[16];
        SECURE_RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static byte[] readHead(Path source, int maxLength) throws IOException {
        try (InputStream in = Files.newInputStream(source)) {
            return in.readNBytes(maxLength);
        }
    }

    private static boolean isGif(byte[] head) {
        return head.length >= 6
                && (Arrays.equals(Arrays.copyOf(head, 6), "GIF87a".getBytes(StandardCharsets.US_ASCII))
                || Arrays.equals(Arrays.copyOf(head, 6), "GIF89a".getBytes(StandardCharsets.US_ASCII)));
    }

    private static boolean isPng(byte[] head) {
        return head.length >= 8
                && head[0] == (byte) 0x89 && head[1] == 0x50 && head[2] == 0x4E && head[3] == 0x47
                && head[4] == 0x0D && head[5] == 0x0A && head[6] == 0x1A && head[7] == 0x0A;
    }

    private static boolean isJpeg(byte[] head) {
        return head.length >= 3 && head[0] == (byte) 0xFF && head[1] == (byte) 0xD8 && head[2] == (byte) 0xFF;
    }

    /**
     * 从文件尾向前找最后一个非 0x00 字节的位置，用于定位 GIF 结束符（忽略尾部 0 填充）
     */
    private static long findLastNonZeroByte(Path source) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(source.toFile(), "r")) {
            long position = raf.length();
            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            while (position > 0) {
                int readLength = (int) Math.min(buffer.length, position);
                position -= readLength;
                raf.seek(position);
                raf.readFully(buffer, 0, readLength);
                for (int i = readLength - 1; i >= 0; i--) {
                    if (buffer[i] != 0) {
                        return position + i;
                    }
                }
            }
            return -1;
        }
    }

    private static void copyBytes(InputStream in, OutputStream out, long count, byte[] buffer) throws IOException {
        long remaining = count;
        while (remaining > 0) {
            int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) {
                throw new IOException("读取文件提前结束，剩余字节：" + remaining);
            }
            out.write(buffer, 0, read);
            remaining -= read;
        }
    }

    private static void moveAtomic(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void main(String[] args) {
        try {
            BufferedImage bufferedImage = gaussianBlur(ImageIO.read(
                    new File("D:\\temp\\pic\\微信图片_2026-07-18_095028_120.jpg")), 4.3);
            ImageIO.write(bufferedImage, "jpeg",
                    new FileOutputStream("D:\\temp\\pic\\Snipaste_2026-12-29_16-22-14_g.png"));
        }catch (Exception e) {
            e.printStackTrace();
        }
    }
}
