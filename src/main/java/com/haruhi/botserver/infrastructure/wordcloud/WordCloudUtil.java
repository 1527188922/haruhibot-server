package com.haruhi.botserver.infrastructure.wordcloud;

import com.haruhi.botserver.shared.constant.RegexEnum;
import com.haruhi.botserver.shared.util.ImageUtil;
import com.kennycason.kumo.CollisionMode;
import com.kennycason.kumo.WordCloud;
import com.kennycason.kumo.WordFrequency;
import com.kennycason.kumo.font.KumoFont;
import com.kennycason.kumo.font.scale.SqrtFontScalar;
import com.kennycason.kumo.image.AngleGenerator;
import com.kennycason.kumo.image.CollisionRaster;
import com.kennycason.kumo.palette.ColorPalette;
import com.kennycason.kumo.wordstart.CenterWordStart;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.logging.log4j.util.Strings;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
public class WordCloudUtil {
    private WordCloudUtil(){}

    /** QQ不支持转发多条消息的占位提示 */
    static final String NO_SUPPORT_TEXT = "你的QQ暂不支持查看&#91;转发多条消息&#93;，请期待后续版本。";
    /** CQ码匹配 */
    static final Pattern CQ_CODE_PATTERN = Pattern.compile(RegexEnum.CQ_CODE_REPLACR.getValue());
    private static final Pattern URL_PATTERN = Pattern.compile("((https?|ftp|gopher|telnet|file|Unsure|http):((//)|(\\\\))+[\\w\\d:#@%/;$()~_?\\+-=\\\\\\.&]*)", Pattern.CASE_INSENSITIVE);
    /** 中英文标点、符号、控制字符 */
    private static final Pattern PUNCT_SYMBOL_PATTERN = Pattern.compile("[\\pP\\p{Punct}\\p{S}\\p{C}]");
    /** 空白字符（含半角/全角空格、换行、制表符） */
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("[\\s\\p{Z}]+");

    /**
     * 设置词的权重
     * @param corpus 已经分词的词料
     * @return key:词语 value:权重
     */
    public static Map<String,Integer> setFrequency(List<String> corpus){
        if (CollectionUtils.isEmpty(corpus)) {
            return null;
        }
        Map<String, Integer> map = new HashMap<>();
        for (String e : corpus) {
            if(map.containsKey(e)){
                Integer frequency = map.get(e) + 1;
                map.put(e,frequency);
            }else{
                map.put(e,1);
            }
        }
        return map;
    }

    /**
     * 旧版 mmseg4j 分词入口（保留兼容，不包含排除词过滤）
     *
     * @deprecated 新代码请通过 {@link WordSegmentStrategyFactory} 获取当前配置的分词策略
     */
    @Deprecated
    public static List<String> mmsegWordSlices(String s){
        return MmsegWordSegmentStrategy.rawWordSlices(s);
    }

    /**
     * 旧版排除词过滤入口（保留兼容）
     *
     * @deprecated 新代码在 {@link MmsegWordSegmentStrategy} 内部完成过滤
     */
    @Deprecated
    public static Map<String,Integer> exclusionsWord(Map<String,Integer> corpus){
        return MmsegWordSegmentStrategy.filterLegacy(corpus);
    }
    /** v2 中心头像直径（像素） */
    private static final int V2_AVATAR_SIZE = 200;
    /** v2 头像与词语之间的留白间距（像素） */
    private static final int V2_AVATAR_GAP = 12;

    /**
     * 生成词云图片（v1：随机起点 + 并发落位）
     * @param corpus
     * @param pngOutputPath 图片输出路径 png结尾
     */
    public static void generateWordCloudImageV1(Map<String,Integer> corpus, String pngOutputPath) {
        log.info("开始生成词云图,词料数量:{}",corpus.size());
        final List<WordFrequency> wordFrequencies = new ArrayList<>(corpus.size());
        // 加载词云有两种方式，一种是在txt文件中统计词出现的个数，另一种是直接给出每个词出现的次数，这里使用第二种
        // 文件格式如下
        for (Map.Entry<String, Integer> item : corpus.entrySet()) {
            wordFrequencies.add(new WordFrequency(item.getKey(),item.getValue()));
        }
        // 生成图片的像素大小  1 照片纵横比
        final Dimension dimension = new Dimension(1024, (int)(1024 * 1));
        final WordCloud wordCloud = new ConcurrentWordCloud(dimension, CollisionMode.PIXEL_PERFECT);
        // 调节词云的稀疏程度，越高越稀疏
        wordCloud.setPadding(10);

        //设置背景色
        wordCloud.setBackgroundColor(new Color(255,255,255));
        //设置背景图片
//        wordCloud.setBackground(new PixelBoundaryBackground(shapePicPath));

        // 颜色模板，不同频率的颜色会不同
        wordCloud.setColorPalette(new ColorPalette(new Color(255, 68, 51), new Color(208, 79, 8), new Color(225, 98, 50), new Color(231, 126, 88), new Color(175, 129, 3), new Color(243, 150, 9)));
        // 设置字体
        java.awt.Font font = new java.awt.Font("楷体", 0, 20);
        wordCloud.setKumoFont(new KumoFont(font));
        // 设置偏转角，角度为0时，字体都是水平的
        // wordCloud.setAngleGenerator(new AngleGenerator(0, 90, 9));
        wordCloud.setAngleGenerator(new AngleGenerator(0));
        // 字体的大小范围，最小是多少，最大是多少
        wordCloud.setFontScalar(new SqrtFontScalar(5, 80));
        wordCloud.build(wordFrequencies);
        wordCloud.writeToFile(pngOutputPath);
    }

    /**
     * 生成词云图片（v2：权重越大越靠近中心 + 正中心头像）
     * <p>
     * 与 v1 的差异：
     * <ul>
     *     <li>按权重降序逐个落位，每个词都从画布中心开始螺旋向外找位置，权重越大越靠近中心；</li>
     *     <li>正中心预留圆形区域绘制头像，避免词语覆盖；</li>
     *     <li>头像下载失败时降级为不画头像、不挖洞，不影响词云生成。</li>
     * </ul>
     *
     * @param corpus        词料及权重
     * @param pngOutputPath 图片输出路径 png结尾
     * @param avatarUrl     正中心头像地址，为空时不绘制头像
     */
    public static void generateWordCloudImageV2(Map<String,Integer> corpus, String pngOutputPath, String avatarUrl) {
        log.info("开始生成词云图(v2),词料数量:{}", corpus.size());
        final List<WordFrequency> wordFrequencies = new ArrayList<>(corpus.size());
        for (Map.Entry<String, Integer> item : corpus.entrySet()) {
            wordFrequencies.add(new WordFrequency(item.getKey(), item.getValue()));
        }
        final Dimension dimension = new Dimension(1024, 1024);

        // 先下载头像：失败则降级为无头像词云
        BufferedImage avatar = null;
        if (avatarUrl != null && !avatarUrl.isBlank()) {
            try {
                avatar = ImageUtil.roundAvatarByUrl(avatarUrl, V2_AVATAR_SIZE);
            } catch (Exception e) {
                log.warn("词云中心头像下载失败，本次不绘制头像 url:{}", avatarUrl, e);
            }
        }

        // 顺序落位，保证权重大的词先占据中心附近位置
        final WordCloud wordCloud = new ConcurrentWordCloud(dimension, CollisionMode.PIXEL_PERFECT, true);
        wordCloud.setPadding(10);
        wordCloud.setBackgroundColor(new Color(255, 255, 255));
        wordCloud.setWordStartStrategy(new CenterWordStart());
        if (avatar != null) {
            // 中心头像区域挖洞，禁止词语覆盖
            final int holeRadius = V2_AVATAR_SIZE / 2 + V2_AVATAR_GAP;
            wordCloud.setBackground(backgroundCollidable -> maskCircle(backgroundCollidable.getCollisionRaster(), dimension, holeRadius));
        }
        wordCloud.setColorPalette(new ColorPalette(new Color(255, 68, 51), new Color(208, 79, 8), new Color(225, 98, 50), new Color(231, 126, 88), new Color(175, 129, 3), new Color(243, 150, 9)));
        java.awt.Font font = new java.awt.Font("楷体", 0, 20);
        wordCloud.setKumoFont(new KumoFont(font));
        wordCloud.setAngleGenerator(new AngleGenerator(0));
        wordCloud.setFontScalar(new SqrtFontScalar(5, 80));
        wordCloud.build(wordFrequencies);

        if (avatar != null) {
            Graphics2D graphics = wordCloud.getBufferedImage().createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(avatar, (dimension.width - avatar.getWidth()) / 2, (dimension.height - avatar.getHeight()) / 2, null);
            graphics.dispose();
        }
        wordCloud.writeToFile(pngOutputPath);
    }

    /**
     * 把以画布中心为圆心的圆形区域标记为不可放置（词语碰撞检测会避开）
     */
    private static void maskCircle(CollisionRaster collisionRaster, Dimension dimension, int radius) {
        int centerX = dimension.width / 2;
        int centerY = dimension.height / 2;
        int minY = Math.max(0, centerY - radius);
        int maxY = Math.min(dimension.height - 1, centerY + radius);
        for (int y = minY; y <= maxY; y++) {
            int dy = y - centerY;
            int dx = (int) Math.sqrt((double) (radius * radius - dy * dy));
            int minX = Math.max(0, centerX - dx);
            int maxX = Math.min(dimension.width - 1, centerX + dx);
            for (int x = minX; x <= maxX; x++) {
                collisionRaster.setPixelIsNotTransparent(x, y);
            }
        }
    }

    /**
     * 公共前置处理：去掉 QQ 不支持转发的占位文本、CQ码、URL、空格、&#91; 和 &#93;、中英文标点、空白字符、换行和制表符，
     * 并做 NFKC 归一化与英文转小写
     */
    static String commonPreprocess(String text) {
        if (Strings.isBlank(text)) {
            return "";
        }
        String s = text.replace(NO_SUPPORT_TEXT, " ");
        s = CQ_CODE_PATTERN.matcher(s).replaceAll(" ");
        s = removeUrl(s);
        s = s.replace("&#91;", " ").replace("&#93;", " ");
        s = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        s = PUNCT_SYMBOL_PATTERN.matcher(s).replaceAll("");
        return WHITESPACE_PATTERN.matcher(s).replaceAll("");
    }

    /**
     * 去掉文本中的URL，各分词策略共用
     */
    static String removeUrl(String commentStr) {
        if (Strings.isBlank(commentStr)) {
            return "";
        }
        Matcher m = URL_PATTERN.matcher(commentStr);
        while (m.find()) {
            String group = m.group(0);
            if (Strings.isBlank(group)) {
                continue;
            }
            commentStr = commentStr.replace(group, "").trim();
        }
        return commentStr;
    }
}
