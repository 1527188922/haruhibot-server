package com.haruhi.botserver.infrastructure.wordcloud;

import com.hankcs.hanlp.restful.HanLPClient;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * HanLP 2.x RESTful 分词策略
 * <p>
 * 调用远程 {@code /parse} 批量接口，把多条文本作为一个字符串数组提交（每条文本独立处理，不拼接），
 * 同时获取粗粒度分词与 PKU 词性，再复用 {@link HanlpWordFilter} 完成过滤。
 */
@Slf4j
public class HanlpRestfulWordSegmentStrategy implements WordSegmentStrategy {

    public static final String AUTH_APPLY_URL = "https://bbs.hanlp.com/t/hanlp2-1-restful-api/53";

    private static final String LANGUAGE_ZH = "zh";
    private static final int TIMEOUT_SECONDS = 15;
    /** 单条文本截断长度（字符） */
    private static final int MAX_TEXT_LENGTH = 800;
    /** 单次批量请求最大文本条数（社区API单请求上限256句，留余量） */
    private static final int MAX_BATCH_SIZE = 100;
    /** 单次批量请求最大字符数（社区API约1.5万字/请求，留余量） */
    private static final int MAX_BATCH_CHARS = 8000;
    /** 粗分任务；必须配合跳过 tok/fine，否则 pos/pku 会按细分结果标注导致数量不一致 */
    private static final String[] TASKS = new String[]{"tok/coarse", "pos/pku"};
    private static final String[] SKIP_TASKS = new String[]{"tok/fine"};
    private static final String KEY_TOK_COARSE = "tok/coarse";
    private static final String KEY_POS_PKU = "pos/pku";

    @Override
    public String code() {
        return WordSegmentStrategyFactory.STRATEGY_HANLP2;
    }

    @Override
    public boolean handlesBatch() {
        return true;
    }

    @Override
    public String extraPreprocess(String text) {
        return text.length() > MAX_TEXT_LENGTH ? text.substring(0, MAX_TEXT_LENGTH) : text;
    }

    @Override
    public List<String> segment(String text) {
        List<String> words = segmentBatch(Collections.singletonList(text));
        return words == null ? Collections.emptyList() : words;
    }

    @Override
    public List<String> segmentBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return Collections.emptyList();
        }
        // 逐条预处理并保持每条消息独立；空文本直接跳过
        List<String> normalizedTexts = new ArrayList<>(texts.size());
        for (String text : texts) {
            String normalized = preprocess(text);
            if (normalized == null || normalized.isBlank()) {
                continue;
            }
            normalizedTexts.add(normalized);
        }
        if (normalizedTexts.isEmpty()) {
            return Collections.emptyList();
        }

        String auth = StringUtils.trimToEmpty(Configs.getStr(ConfigKey.WORD_CLOUD_HANLP_RESTFUL_AUTH));
        if (StringUtils.isBlank(auth)) {
            throw new IllegalStateException("HanLP 2.x RESTful策略未配置apikey，请先在配置管理中配置"
                    + ConfigKey.WORD_CLOUD_HANLP_RESTFUL_AUTH.getKey()
                    + "，申请地址：" + AUTH_APPLY_URL);
        }
        String url = StringUtils.trimToEmpty(Configs.getStr(ConfigKey.WORD_CLOUD_HANLP_RESTFUL_URL));
        url = normalizeBaseUrl(url);
        if (StringUtils.isBlank(url)) {
            throw new IllegalStateException("HanLP 2.x RESTful策略未配置接口地址"
                    + ConfigKey.WORD_CLOUD_HANLP_RESTFUL_URL.getKey());
        }
        HanLPClient client = new HanLPClient(url, auth, LANGUAGE_ZH, TIMEOUT_SECONDS);

        List<String> result = new ArrayList<>();
        int index = 0;
        int batchCount = 0;
        while (index < normalizedTexts.size()) {
            List<String> batch = new ArrayList<>();
            int batchChars = 0;
            while (index < normalizedTexts.size() && batch.size() < MAX_BATCH_SIZE) {
                String next = normalizedTexts.get(index);
                if (!batch.isEmpty() && batchChars + next.length() > MAX_BATCH_CHARS) {
                    break;
                }
                batch.add(next);
                batchChars += next.length();
                index++;
            }
            result.addAll(callBatch(client, batch));
            batchCount++;
        }
        log.info("HanLP 2.x RESTful分词完成: 文本数={}, 请求批次数={}", normalizedTexts.size(), batchCount);
        return result;
    }

    private static String normalizeBaseUrl(String url) {
        if (url == null) {
            return "";
        }
        String result = url.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.endsWith("/parse")) {
            result = result.substring(0, result.length() - "/parse".length());
        }
        return result;
    }

    private static List<String> callBatch(HanLPClient client, List<String> sentences) {
        Map<String, List> doc;
        try {
            doc = client.parse(sentences.toArray(new String[0]), TASKS, SKIP_TASKS);
        } catch (IOException e) {
            throw new IllegalStateException("HanLP 2.x RESTful请求失败：" + e.getMessage(), e);
        } catch (Exception e) {
            throw new IllegalStateException("HanLP 2.x RESTful请求异常：" + e.getMessage(), e);
        }
        if (doc == null) {
            throw new IllegalStateException("HanLP 2.x RESTful返回结果为空");
        }
        Object tokObj = doc.get(KEY_TOK_COARSE);
        Object posObj = doc.get(KEY_POS_PKU);
        if (!(tokObj instanceof List<?> tokenRows)) {
            throw new IllegalStateException("HanLP 2.x RESTful返回结果缺少" + KEY_TOK_COARSE);
        }
        if (!(posObj instanceof List<?> posRows)) {
            throw new IllegalStateException("HanLP 2.x RESTful返回结果缺少" + KEY_POS_PKU);
        }
        if (tokenRows.size() != sentences.size() || posRows.size() != tokenRows.size()) {
            throw new IllegalStateException("HanLP 2.x RESTful返回结果数量与输入文本数量不一致: 输入="
                    + sentences.size() + ", 分词=" + tokenRows.size() + ", 词性=" + posRows.size());
        }
        List<String> result = new ArrayList<>();
        for (int i = 0; i < tokenRows.size(); i++) {
            Object rowObj = tokenRows.get(i);
            Object posRowObj = posRows.get(i);
            if (!(rowObj instanceof List<?> tokens) || !(posRowObj instanceof List<?> poses)) {
                throw new IllegalStateException("HanLP 2.x RESTful返回的句子结果格式不正确，索引=" + i);
            }
            if (tokens.size() != poses.size()) {
                throw new IllegalStateException("HanLP 2.x RESTful返回的分词与词性数量不一致，索引=" + i
                        + ", 分词=" + tokens.size() + ", 词性=" + poses.size());
            }
            for (int j = 0; j < tokens.size(); j++) {
                Object token = tokens.get(j);
                Object pos = poses.get(j);
                if (token == null || pos == null) {
                    continue;
                }
                String word = HanlpWordFilter.filter(String.valueOf(token), String.valueOf(pos));
                if (word != null) {
                    result.add(word);
                }
            }
        }
        return result;
    }
}
