package com.haruhi.botserver.infrastructure.wordcloud;

import com.alibaba.fastjson.JSONObject;
import com.hankcs.hanlp.HanLP;
import com.hankcs.hanlp.dictionary.CustomDictionary;
import com.hankcs.hanlp.seg.common.Term;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 本地 HanLP 分词策略（HanLP 1.x portable）
 * <p>
 * 相比旧版 mmseg4j 的语料处理优化：
 * <ul>
 *     <li>语料归一化：去除URL/CQ码/标点/符号，全半角归一为半角，英文统一小写</li>
 *     <li>长度过滤放宽到 2~8 个字符，过滤纯数字与不含文字的词</li>
 *     <li>使用 HanLP 内置停用词表，并复用旧版 mmseg4j 的手工排除词</li>
 *     <li>按词性白名单只保留实词（名词/动词/形容词/成语/习用语/简称等）</li>
 *     <li>支持配置自定义词典补充群聊/弹幕专有词，配置变化实时同步</li>
 * </ul>
 */
public class HanlpWordSegmentStrategy implements WordSegmentStrategy {

    /** 自定义词词性与词频，词性用nz保证能通过白名单 */
    private static final String CUSTOM_WORD_NATURE = "nz 1000";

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
    public Set<String> exclusionWords() {
        return MmsegWordSegmentStrategy.EXCLUSIONS_LIST;
    }

    @Override
    public List<String> segment(String text) {
        String normalized = preprocess(text);
        if (normalized == null || normalized.isBlank()) {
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
        Set<String> exclusions = exclusionWords();
        List<String> result = new ArrayList<>(terms.size());
        for (Term term : terms) {
            if (term == null || term.word == null) {
                continue;
            }
            String word = HanlpWordFilter.filter(term.word, term.nature == null ? null : term.nature.toString());
            if (word != null && !exclusions.contains(word)) {
                result.add(word);
            }
        }
        return result;
    }

    public static void main(String[] args) {
        List<Term> segment = HanLP.segment("商品和服务。晓美焰来到北京立方庭参观自然语义科技公司。");
        System.out.println(JSONObject.toJSONString(segment.stream().map(term -> term.word).toList()));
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
            if (word.length() >= HanlpWordFilter.MIN_WORD_LENGTH) {
                words.add(word);
            }
        }
        return words;
    }
}
