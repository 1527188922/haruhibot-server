package com.haruhi.botserver.infrastructure.wordcloud;

import com.chenlb.mmseg4j.ComplexSeg;
import com.chenlb.mmseg4j.Dictionary;
import com.chenlb.mmseg4j.MMSeg;
import com.chenlb.mmseg4j.Seg;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 旧版 mmseg4j 分词策略
 * <p>
 * 完整保留原有 mmseg4j 词典、ComplexSeg 分词以及手工排除词/长度过滤逻辑，
 * 通过配置切换回 {@code mmseg} 时与原行为一致。
 */
@Slf4j
public class MmsegWordSegmentStrategy implements WordSegmentStrategy {

    /** 旧版手工排除词，保留原样；同时供 HanLP 等其他策略复用 */
    static final Set<String> EXCLUSIONS_LIST = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(new String[]{
            "怎么", "没有", "都不", "也要", "了的", "还能", "又在", "你又", "我才", "不到", "我也", "用来",
            "只能", "我说", "换个", "能有", "学人", "不然", "这一", "搞了", "放了", "是的", "想要", "还要", "不算", "不会", "有人", "能看",
            "也是", "还不", "了吧", "我不", "之一", "以看", "会被", "也得", "接着", "下去", "更严", "能放", "不太", "挂在", "亦或", "全是",
            "还用", "说中", "看样子", "一拍", "家里", "看着", "没啥", "可是", "都没", "步子", "又来", "你们", "应该", "哪里", "那个", "过了",
            "我想", "这种", "就是", "为了", "一下", "其他", "只有", "一点", "下来", "一样", "真是", "倒是", "的话", "至少", "以为", "时候",
            "反正", "还好", "个月", "我的", "只要", "来着", "居然", "看过", "之类", "不起", "要是", "看到", "那不", "还行", "看了", "这么",
            "是个", "罢了", "就不", "也没", "是不是", "不是", "又不", "甚至", "有个", "给我", "可以", "所以", "他是", "都是", "不用", "之前",
            "之后", "三个", "还是", "让我", "你这", "或者", "很多", "很少", "就会", "那种", "是一", "多了", "看不", "用的", "两个", "一名",
            "一只", "一些", "是真", "什么", "就好", "这是", "这样", "惨的", "写的", "不住", "但是", "也有", "好像", "这个", "住了", "但到",
            "跟我", "一个", "好多", "好少", "他之", "你的", "1k", "不过", "经常", "一起", "是谁", "有些", "他的", "那就", "来个", "打不",
            "你是", "我是", "也不", "不了", "自己的", "那么", "不出", "更有", "也能", "人的", "14", "31", "几个", "只是", "除了", "下一",
            "下了", "之主", "到了", "来的", "请使用", "大笑", "获取", "一代", "都有", "有点", "内容", "那些", "其实", "一条", "我都", "主要",
            "这人", "有所", "大而", "宁可", "上看", "别的", "这才", "出来", "是说", "放音", "就算", "能成", "脸的", "你有", "这还", "会有",
            "面的", "边上", "先试", "又可", "我一", "正在", "58r", "又被", "是我", "还有", "你用", "一台", "比我", "说是", "跟他", "行了",
            "可能","看来","估计","照搬","查验","放在","最高","正常","范围"
    })));

    /** 旧版白名单，保留原样 */
    private static final Set<String> PASS_LIST = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(new String[]{"杀"})));

    @Override
    public String code() {
        return WordSegmentStrategyFactory.STRATEGY_MMSEG;
    }

    @Override
    public Set<String> exclusionWords() {
        return EXCLUSIONS_LIST;
    }

    @Override
    public List<String> segment(String s) {
        List<String> words = rawWordSlices(s);
        if (words == null) {
            return Collections.emptyList();
        }
        return words.stream().filter(MmsegWordSegmentStrategy::acceptLegacy).collect(Collectors.toList());
    }

    /**
     * 原有 mmseg4j 分词逻辑（不包含排除词过滤），返回原始分词结果
     */
    public static List<String> rawWordSlices(String s) {
        if (Strings.isBlank(s)) {
            return null;
        }
        String replace = replace(s);
        if (Strings.isBlank(replace)) {
            return null;
        }
        StringReader input = null;
        List<String> wordList;
        try {
            input = new StringReader(replace);
            Seg seg = new ComplexSeg(dictionary());//Complex分词
            MMSeg mmSeg = new MMSeg(input, seg);
            com.chenlb.mmseg4j.Word word;
            wordList = new ArrayList<>();
            while ((word = mmSeg.next()) != null) {
                //word是单个分出的词
                wordList.add(word.getString());
            }
            return wordList;
        } catch (IOException e) {
            log.error("mmseg4j分词发生异常", e);
            return null;
        } finally {
            if (input != null) {
                input.close();
            }
        }
    }

    /**
     * 旧版排除词过滤逻辑（供兼容入口 {@link WordCloudUtil#exclusionsWord(Map)} 使用）
     */
    static Map<String, Integer> filterLegacy(Map<String, Integer> corpus) {
        if (Objects.isNull(corpus)) {
            return null;
        }
        return corpus.entrySet().stream()
                .filter(e -> acceptLegacy(e.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static boolean acceptLegacy(String word) {
        if (Strings.isBlank(word)) {
            return false;
        }
        if (PASS_LIST.contains(word)) {
            return true;
        }
        if (word.length() <= 1 || word.length() > 4) {
            return false;
        }
        try {
            Integer.valueOf(word);
            return false;
        } catch (Exception e) {
        }
        return !EXCLUSIONS_LIST.contains(word);
    }

    private static String replace(String s) {
        return WordCloudUtil.removeUrl(WordCloudUtil.CQ_CODE_PATTERN.matcher(s.replace(WordCloudUtil.NO_SUPPORT_TEXT, "")).replaceAll(""))
                .trim().replace(" ", "")
                .replaceAll("&#93;|&#91;", "")
                .replaceAll("[\\pP\\p{Punct}]", "")
                .replaceAll("\\s*|\r|\n|\t", "");
    }

    /**
     * 词典延迟到真正使用旧版策略时再加载，避免默认 HanLP 策略时浪费启动时间和内存
     */
    private static Dictionary dictionary() {
        return DictionaryHolder.DIC;
    }

    private static class DictionaryHolder {
        private static final Dictionary DIC = initDictionary();
    }

    /**
     * 将 haruhi-bot/lib/mmseg4j-core-1.10.0.jar!/data 目录提前生成完成
     */
    private static Dictionary initDictionary() {
        log.info("开始初始化分词词库文件...");
        Dictionary dic = Dictionary.getInstance();
        log.info("初始化分词词库完成");
        return dic;
    }
}
