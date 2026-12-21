package com.haruhi.botserver.infrastructure.wordcloud;

import com.hankcs.hanlp.dictionary.stopword.CoreStopWordDictionary;

import java.util.Locale;

/**
 * HanLP 分词策略共用的词语过滤规则
 * <p>
 * 本地 HanLP 1.x 策略、HanLP 2.x RESTful 策略与 DeepSeek 策略共用同一套规则，保证词云输出风格一致。
 */
final class HanlpWordFilter {

    private HanlpWordFilter() {
    }

    static final int MIN_WORD_LENGTH = 2;
    static final int MAX_WORD_LENGTH = 8;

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
        return filterWord(rawWord, MIN_WORD_LENGTH, MAX_WORD_LENGTH);
    }

    /**
     * 不限最大长度的硬过滤规则（长度下限、含字母、停用词），供无长度上限的本地分词策略复用
     *
     * @param rawWord 原始词
     * @return 归一化后的小写词，不满足规则返回 null
     */
    static String filterWordUnbounded(String rawWord) {
        return filterWord(rawWord, MIN_WORD_LENGTH, Integer.MAX_VALUE);
    }

    private static String filterWord(String rawWord, int minLength, int maxLength) {
        if (rawWord == null) {
            return null;
        }
        String word = rawWord.trim().toLowerCase(Locale.ROOT);
        if (word.length() < minLength || word.length() > maxLength) {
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
