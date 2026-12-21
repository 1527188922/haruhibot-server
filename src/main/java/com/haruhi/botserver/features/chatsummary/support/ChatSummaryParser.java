package com.haruhi.botserver.features.chatsummary.support;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.features.chatsummary.model.ChatSummaryContent;
import com.haruhi.botserver.features.chatsummary.model.ChatSummarySpeaker;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 校验并解析模型输出的聊天总结 JSON。
 * <p>
 * 模型输出直接用成员表里的称呼引用成员，这里按称呼解析成 userId + 姓名快照；
 * 原话 quote 必须能在该成员当天的已清洗消息里逐字找到，找不到就丢弃，避免编造。
 */
public final class ChatSummaryParser {

    private ChatSummaryParser() {
    }

    public static ChatSummaryContent parse(String raw,
                                            List<ChatSummarySpeaker> speakers,
                                            Map<Long, List<String>> messagesByUser,
                                            ChatSummaryContent.SummaryStats stats) {
        String text = stripCodeFence(raw);
        if (StringUtils.isBlank(text)) {
            throw new ParseException("模型输出为空");
        }
        JSONObject root;
        try {
            root = JSON.parseObject(text);
        } catch (Exception e) {
            throw new ParseException("模型输出不是合法 JSON", e);
        }
        if (root == null) {
            throw new ParseException("模型输出不是 JSON 对象");
        }

        String title = limit(clean(root.getString("title")), 40);
        String verdict = limit(clean(root.getString("verdict")), 120);
        if (StringUtils.isBlank(title) || StringUtils.isBlank(verdict)) {
            throw new ParseException("缺少 title 或 verdict");
        }

        Map<String, ChatSummarySpeaker> byName = new HashMap<>();
        if (speakers != null) {
            for (ChatSummarySpeaker speaker : speakers) {
                if (speaker != null && speaker.name() != null) {
                    byName.put(speaker.name(), speaker);
                }
            }
        }

        ChatSummaryContent content = new ChatSummaryContent();
        content.setTitle(title);
        content.setVerdict(verdict);
        content.setStats(stats == null ? new ChatSummaryContent.SummaryStats() : stats);
        content.setTopics(parseTopics(array(root, "topics"), byName));
        content.setMoments(parseMoments(array(root, "moments"), byName, messagesByUser));
        content.setPeople(parsePeople(array(root, "people"), byName));
        content.setKeywords(parseKeywords(array(root, "keywords")));
        return content;
    }

    private static List<ChatSummaryContent.Topic> parseTopics(JSONArray array,
                                                              Map<String, ChatSummarySpeaker> byName) {
        List<ChatSummaryContent.Topic> result = new ArrayList<>();
        if (array == null) {
            return result;
        }
        for (int i = 0; i < array.size() && result.size() < 4; i++) {
            JSONObject item = objectAt(array, i);
            if (item == null) {
                continue;
            }
            String title = limit(clean(item.getString("title")), 30);
            String summary = limit(clean(item.getString("summary")), 160);
            if (StringUtils.isBlank(title) || StringUtils.isBlank(summary)) {
                continue;
            }
            ChatSummaryContent.Topic topic = new ChatSummaryContent.Topic();
            topic.setTitle(title);
            topic.setSummary(summary);
            topic.setMembers(resolveMembers(array(item, "members"), byName));
            result.add(topic);
        }
        return result;
    }

    private static List<ChatSummaryContent.Moment> parseMoments(JSONArray array,
                                                                Map<String, ChatSummarySpeaker> byName,
                                                                Map<Long, List<String>> messagesByUser) {
        List<ChatSummaryContent.Moment> result = new ArrayList<>();
        if (array == null) {
            return result;
        }
        for (int i = 0; i < array.size() && result.size() < 3; i++) {
            JSONObject item = objectAt(array, i);
            if (item == null) {
                continue;
            }
            String name = clean(item.getString("name"));
            ChatSummarySpeaker speaker = byName.get(name);
            if (speaker == null) {
                continue;
            }
            String quote = clean(item.getString("quote"));
            quote = stripWrappingQuotes(quote);
            if (quote.length() > 120) {
                quote = quote.substring(0, 120);
            }
            if (StringUtils.isBlank(quote) || placeholderOnlyQuote(quote)) {
                continue;
            }
            if (!quoteExists(speaker.userId(), quote, messagesByUser)) {
                continue;
            }
            ChatSummaryContent.Moment moment = new ChatSummaryContent.Moment();
            moment.setUserId(speaker.userId());
            moment.setName(speaker.name());
            moment.setQuote(quote);
            moment.setComment(limit(clean(item.getString("comment")), 80));
            result.add(moment);
        }
        return result;
    }

    private static List<ChatSummaryContent.Person> parsePeople(JSONArray array,
                                                               Map<String, ChatSummarySpeaker> byName) {
        List<ChatSummaryContent.Person> result = new ArrayList<>();
        if (array == null) {
            return result;
        }
        for (int i = 0; i < array.size() && result.size() < 4; i++) {
            JSONObject item = objectAt(array, i);
            if (item == null) {
                continue;
            }
            String name = clean(item.getString("name"));
            ChatSummarySpeaker speaker = byName.get(name);
            if (speaker == null) {
                continue;
            }
            String label = limit(clean(item.getString("label")), 20);
            String reason = limit(clean(item.getString("reason")), 80);
            if (StringUtils.isBlank(label)) {
                continue;
            }
            ChatSummaryContent.Person person = new ChatSummaryContent.Person();
            person.setUserId(speaker.userId());
            person.setName(speaker.name());
            person.setLabel(label);
            person.setReason(reason);
            result.add(person);
        }
        return result;
    }

    private static List<String> parseKeywords(JSONArray array) {
        List<String> result = new ArrayList<>();
        if (array == null) {
            return result;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < array.size() && result.size() < 8; i++) {
            Object value = array.get(i);
            if (value == null) {
                continue;
            }
            String word = limit(clean(String.valueOf(value)), 20);
            if (StringUtils.isBlank(word) || !seen.add(word)) {
                continue;
            }
            result.add(word);
        }
        return result;
    }

    private static List<ChatSummaryContent.MemberRef> resolveMembers(JSONArray array,
                                                                     Map<String, ChatSummarySpeaker> byName) {
        List<ChatSummaryContent.MemberRef> result = new ArrayList<>();
        if (array == null) {
            return result;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < array.size() && result.size() < 5; i++) {
            Object value = array.get(i);
            if (value == null) {
                continue;
            }
            String name = clean(String.valueOf(value));
            if (!seen.add(name)) {
                continue;
            }
            ChatSummarySpeaker speaker = byName.get(name);
            if (speaker == null) {
                continue;
            }
            ChatSummaryContent.MemberRef member = new ChatSummaryContent.MemberRef();
            member.setUserId(speaker.userId());
            member.setName(speaker.name());
            result.add(member);
        }
        return result;
    }

    private static boolean quoteExists(long userId, String quote, Map<Long, List<String>> messagesByUser) {
        if (messagesByUser == null) {
            return false;
        }
        List<String> messages = messagesByUser.get(userId);
        if (messages == null || messages.isEmpty()) {
            return false;
        }
        String target = normalizeForMatch(quote);
        if (target.isEmpty()) {
            return false;
        }
        for (String message : messages) {
            if (normalizeForMatch(message).contains(target)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeForMatch(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", "").trim();
    }

    private static boolean placeholderOnlyQuote(String quote) {
        String text = quote.replaceAll("\\[[^\\]]*]", "");
        text = text.replaceAll("[\\s\\p{Punct}，。！？、；：“”‘’（）《》【】…—-]+", "");
        return text.isEmpty();
    }

    private static String stripWrappingQuotes(String text) {
        if (text == null) {
            return "";
        }
        String value = text.trim();
        boolean changed = true;
        while (changed && !value.isEmpty()) {
            changed = false;
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ("“\"「『‘'".indexOf(first) >= 0) {
                value = value.substring(1).trim();
                changed = true;
            } else if ("”\"」』’'".indexOf(last) >= 0) {
                value = value.substring(0, value.length() - 1).trim();
                changed = true;
            }
        }
        while (value.endsWith("…") || value.endsWith("...")) {
            if (value.endsWith("...")) {
                value = value.substring(0, value.length() - 3).trim();
            } else {
                value = value.substring(0, value.length() - 1).trim();
            }
        }
        return value;
    }

    private static JSONArray array(JSONObject root, String key) {
        try {
            Object value = root.get(key);
            if (value instanceof JSONArray array) {
                return array;
            }
            if (value instanceof Iterable<?> iterable) {
                JSONArray array = new JSONArray();
                for (Object item : iterable) {
                    array.add(item);
                }
                return array;
            }
        } catch (Exception ignored) {
            // 非数组字段按空数组处理
        }
        return null;
    }

    private static JSONObject objectAt(JSONArray array, int index) {
        try {
            Object value = array.get(index);
            if (value instanceof JSONObject object) {
                return object;
            }
            if (value instanceof Map<?, ?> map) {
                JSONObject object = new JSONObject();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    object.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                return object;
            }
        } catch (Exception ignored) {
            // 单条格式异常直接跳过
        }
        return null;
    }

    private static String stripCodeFence(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            if (firstLineEnd < 0) {
                return "";
            }
            text = text.substring(firstLineEnd + 1);
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3);
            }
        }
        return text.trim();
    }

    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", " ").trim();
    }

    private static String limit(String text, int max) {
        if (text == null) {
            return "";
        }
        if (text.codePointCount(0, text.length()) <= max) {
            return text;
        }
        int end = text.offsetByCodePoints(0, max);
        return text.substring(0, end) + "…";
    }

    public static class ParseException extends RuntimeException {
        public ParseException(String message) {
            super(message);
        }

        public ParseException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
