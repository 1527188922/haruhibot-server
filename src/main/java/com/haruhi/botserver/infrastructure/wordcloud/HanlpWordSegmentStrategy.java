package com.haruhi.botserver.infrastructure.wordcloud;

import com.hankcs.hanlp.HanLP;
import com.hankcs.hanlp.dictionary.CustomDictionary;
import com.hankcs.hanlp.dictionary.stopword.CoreStopWordDictionary;
import com.hankcs.hanlp.seg.common.Term;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import lombok.extern.slf4j.Slf4j;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Pattern;

/**
 * HanLP 分词策略
 * <p>
 * 相比旧版 mmseg4j 的语料处理优化：
 * <ul>
 *     <li>语料归一化：去除URL/CQ码/标点/符号，全半角归一为半角，英文统一小写</li>
 *     <li>长度过滤放宽到 2~8 个字符，过滤纯数字与不含文字的词</li>
 *     <li>使用 HanLP 内置停用词表，不再手工维护排除词</li>
 *     <li>按词性白名单只保留实词（名词/动词/形容词/成语/习用语/简称等）</li>
 *     <li>支持配置自定义词典补充群聊/弹幕专有词，配置变化实时同步</li>
 * </ul>
 */
@Slf4j
public class HanlpWordSegmentStrategy implements WordSegmentStrategy {

    private static final int MIN_WORD_LENGTH = 2;
    private static final int MAX_WORD_LENGTH = 8;
    /** 自定义词词性与词频，词性用nz保证能通过白名单 */
    private static final String CUSTOM_WORD_NATURE = "nz 1000";

    private static final String PUNCT_SYMBOL_CLASS = "[\\pP\\p{Punct}\\p{S}\\p{C}]";
    /** 汉字之间的标点/符号直接去掉，保持中文上下文连续，避免破坏 HanLP 对词语和专名的切分 */
    private static final Pattern HAN_PUNCT_PATTERN = Pattern.compile("(?<=\\p{IsHan})" + PUNCT_SYMBOL_CLASS + "+(?=\\p{IsHan})");
    /** 其余标点/符号替换为空格，避免把英文单词或数字粘在一起 */
    private static final Pattern PUNCT_SYMBOL_PATTERN = Pattern.compile(PUNCT_SYMBOL_CLASS + "+");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    /**
     * 保护 HanLP 动态自定义词典：分词读锁、同步自定义词写锁，避免并发修改词典
     */
    private static final ReentrantReadWriteLock DICTIONARY_LOCK = new ReentrantReadWriteLock();
    private static final Object CUSTOM_WORD_SYNC_LOCK = new Object();
    /** 上一次已同步到 HanLP 的自定义词配置 */
    private static volatile Set<String> appliedCustomWords = Collections.emptySet();
    /** 由本策略实际新增进 HanLP 词典的词，移除配置时只移除这部分，避免误删内置词 */
    private static final Set<String> addedCustomWords = new HashSet<>();

    @Override
    public String code() {
        return WordSegmentStrategyFactory.STRATEGY_HANLP;
    }

    @Override
    public List<String> segment(String text) {
        String normalized = normalize(text);
        if (normalized.isBlank()) {
            return Collections.emptyList();
        }
        syncCustomWords();
        List<Term> terms;
        DICTIONARY_LOCK.readLock().lock();
        try {
            terms = HanLP.segment(normalized);
        } finally {
            DICTIONARY_LOCK.readLock().unlock();
        }
        List<String> result = new ArrayList<>(terms.size());
        for (Term term : terms) {
            if (term == null || term.word == null) {
                continue;
            }
            String word = term.word.trim().toLowerCase(Locale.ROOT);
            if (word.length() < MIN_WORD_LENGTH || word.length() > MAX_WORD_LENGTH) {
                continue;
            }
            if (!isKeepNature(term.nature == null ? null : term.nature.toString())) {
                continue;
            }
            if (!containsLetter(word)) {
                continue;
            }
            if (CoreStopWordDictionary.contains(word)) {
                continue;
            }
            result.add(word);
        }
        return result;
    }

    /**
     * 语料预处理：去噪 + NFKC归一化 + 转小写 + 标点/符号转空格
     */
    private static String normalize(String text) {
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

    /**
     * 把配置中的自定义词典同步到 HanLP 自定义词典，配置未变化时直接返回
     */
    private static void syncCustomWords() {
        Set<String> next = readConfiguredCustomWords();
        if (next.equals(appliedCustomWords)) {
            return;
        }
        synchronized (CUSTOM_WORD_SYNC_LOCK) {
            if (next.equals(appliedCustomWords)) {
                return;
            }
            DICTIONARY_LOCK.writeLock().lock();
            try {
                Set<String> previous = appliedCustomWords;
                for (String word : previous) {
                    if (!next.contains(word) && addedCustomWords.remove(word)) {
                        CustomDictionary.remove(word);
                    }
                }
                for (String word : next) {
                    if (previous.contains(word) || CustomDictionary.contains(word)) {
                        continue;
                    }
                    if (CustomDictionary.add(word, CUSTOM_WORD_NATURE)) {
                        addedCustomWords.add(word);
                    }
                }
                appliedCustomWords = Collections.unmodifiableSet(next);
            } finally {
                DICTIONARY_LOCK.writeLock().unlock();
            }
        }
    }

    private static Set<String> readConfiguredCustomWords() {
        List<String> configured = Configs.getStrList(ConfigKey.WORD_CLOUD_CUSTOM_WORDS);
        if (configured.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> words = new LinkedHashSet<>();
        for (String item : configured) {
            if (item == null) {
                continue;
            }
            String word = item.trim().toLowerCase(Locale.ROOT);
            if (word.length() >= MIN_WORD_LENGTH) {
                words.add(word);
            }
        }
        return words;
    }
}
