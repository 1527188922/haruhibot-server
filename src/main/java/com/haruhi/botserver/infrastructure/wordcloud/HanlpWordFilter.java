package com.haruhi.botserver.infrastructure.wordcloud;

import com.hankcs.hanlp.dictionary.stopword.CoreStopWordDictionary;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * HanLP 分词策略共用的语料归一化与词语过滤规则
 * <p>
 * 本地 HanLP 1.x 策略与 HanLP 2.x RESTful 策略共用同一套规则，保证两种策略输出的词云风格一致。
 */
final class HanlpWordFilter {

    private HanlpWordFilter() {
    }

    static final int MIN_WORD_LENGTH = 2;
    static final int MAX_WORD_LENGTH = 8;

    private static final String PUNCT_SYMBOL_CLASS = "[\\pP\\p{Punct}\\p{S}\\p{C}]";
    /** 汉字之间的标点/符号直接去掉，保持中文上下文连续，避免破坏 HanLP 对词语和专名的切分 */
    private static final Pattern HAN_PUNCT_PATTERN = Pattern.compile("(?<=\\p{IsHan})" + PUNCT_SYMBOL_CLASS + "+(?=\\p{IsHan})");
    /** 其余标点/符号替换为空格，避免把英文单词或数字粘在一起 */
    private static final Pattern PUNCT_SYMBOL_PATTERN = Pattern.compile(PUNCT_SYMBOL_CLASS + "+");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    /**
     * 语料预处理：去噪 + NFKC归一化 + 转小写 + 标点处理
     */
    static String normalize(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String s = text.replace(WordCloudUtil.NO_SUPPORT_TEXT, " ");
        s = WordCloudUtil.CQ_CODE_PATTERN.matcher(s).replaceAll(" ");
        s = WordCloudUtil.removeUrl(s);
        s = s.replace("&#91;", " ").replace("&#93;", " ");
        s = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        s = HAN_PUNCT_PATTERN.matcher(s).replaceAll("");
        s = PUNCT_SYMBOL_PATTERN.matcher(s).replaceAll(" ");
        return WHITESPACE_PATTERN.matcher(s).replaceAll(" ").trim();
    }

    /**
     * 判断单个词是否保留，保留时返回归一化后的小写词，否则返回 null
     *
     * @param rawWord 原始词
     * @param nature  词性（HanLP 1.x 的 Nature 或 2.x 的 PKU 词性字符串）
     */
    static String filter(String rawWord, String nature) {
        if (!isKeepNature(nature)) {
            return null;
        }
        return filterWord(rawWord);
    }

    /**
     * 不依赖词性的硬过滤规则（长度、含字母、停用词），供 DeepSeek 等模型分词策略复用同一套词云输出规范
     *
     * @param rawWord 原始词
     * @return 归一化后的小写词，不满足规则返回 null
     */
    static String filterWord(String rawWord) {
        if (rawWord == null) {
            return null;
        }
        String word = rawWord.trim().toLowerCase(Locale.ROOT);
        if (word.length() < MIN_WORD_LENGTH || word.length() > MAX_WORD_LENGTH) {
            return null;
        }
        if (!containsLetter(word)) {
            return null;
        }
        if (CoreStopWordDictionary.contains(word)) {
            return null;
        }
        return word;
    }

    /**
     * 词性白名单：保留名词、动词、形容词、成语、习用语、简称等实词
     */
    private static boolean isKeepNature(String nature) {
        if (nature == null || nature.isEmpty()) {
            return false;
        }
        // ad（副形词）多为“太多”等修饰性词，不作为词云候选
        if (nature.startsWith("ad")) {
            return false;
        }
        return switch (nature.charAt(0)) {
            case 'n', 'v', 'a', 'i', 'l', 'j' -> true;
            default -> false;
        };
    }

    /**
     * 过滤纯数字、纯标点/符号等不含文字的词
     */
    private static boolean containsLetter(String word) {
        return word.codePoints().anyMatch(Character::isLetter);
    }
}
