package com.haruhi.botserver.features.chatsummary.support;

import com.alibaba.fastjson.JSONObject;
import org.apache.commons.lang3.StringUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把聊天记录里的原始 CQ 码转成给 AI 看的纯文本占位符。
 * <p>
 * 与 WebUI 聊天组件保持同一套占位语义；图片链接前一天就已失效，因此不读取、不下载、
 * 不透传任何图片 URL。json 卡片只尝试提取标题/摘要文本，其余类型一律只保留占位符。
 */
public final class ChatSummaryMessageNormalizer {

    private static final Pattern CQ_PATTERN = Pattern.compile("\\[CQ:([a-zA-Z0-9_.-]+)((?:,[^\\]]*)?)]");
    private static final Pattern ATTR_SPLIT = Pattern.compile(",(?=[a-zA-Z0-9_.-]+=)");
    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);
    private static final int CARD_SUMMARY_MAX = 40;

    private ChatSummaryMessageNormalizer() {
    }

    /**
     * @param raw    聊天记录表 content 字段（原始消息，可能含 CQ 码）
     * @param selfId 当前 bot 的 QQ 号，用于把 @机器人 显示成“@机器人”
     */
    public static String normalize(String raw, long selfId) {
        if (StringUtils.isBlank(raw)) {
            return "";
        }
        Matcher matcher = CQ_PATTERN.matcher(raw);
        StringBuilder sb = new StringBuilder(raw.length());
        int lastIndex = 0;
        while (matcher.find()) {
            if (matcher.start() > lastIndex) {
                sb.append(decodeCqEntities(raw.substring(lastIndex, matcher.start())));
            }
            String type = matcher.group(1);
            Map<String, String> attrs = parseAttrs(matcher.group(2));
            sb.append(toText(type, attrs, selfId));
            lastIndex = matcher.end();
        }
        if (lastIndex < raw.length()) {
            sb.append(decodeCqEntities(raw.substring(lastIndex)));
        }
        return collapse(sb.toString());
    }

    private static String toText(String type, Map<String, String> attrs, long selfId) {
        if (type == null) {
            return "";
        }
        return switch (type) {
            case "image" -> "[图片]";
            case "mface", "sface", "bface" -> "[表情]";
            case "face" -> facePlaceholder(attrs.get("raw"));
            case "at" -> atText(attrs, selfId);
            case "reply" -> "[回复]";
            case "forward", "node" -> "[聊天记录]";
            case "video" -> "[视频]";
            case "record", "tts" -> "[语音]";
            case "file" -> "[文件]";
            case "json" -> jsonCardText(attrs.get("data"));
            case "xml", "cardimage" -> "[卡片消息]";
            case "share" -> "[链接]";
            case "music" -> "[音乐]";
            case "location" -> "[位置]";
            case "contact" -> "[名片]";
            case "redbag" -> "[红包]";
            case "gift" -> "[礼物]";
            case "poke", "shake" -> "[戳一戳]";
            case "dice" -> "[骰子]";
            case "rps" -> "[猜拳]";
            default -> "[消息]";
        };
    }

    private static Map<String, String> parseAttrs(String attrText) {
        Map<String, String> attrs = new HashMap<>();
        if (StringUtils.isBlank(attrText)) {
            return attrs;
        }
        String body = attrText.startsWith(",") ? attrText.substring(1) : attrText;
        for (String pair : ATTR_SPLIT.split(body)) {
            int index = pair.indexOf('=');
            if (index <= 0) {
                continue;
            }
            attrs.put(pair.substring(0, index).trim(), decodeCqEntities(pair.substring(index + 1)));
        }
        return attrs;
    }

    /**
     * 还原 CQ 码转义；&amp; 必须最后还原，避免二次解码。
     */
    static String decodeCqEntities(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text
                .replace("&#91;", "[")
                .replace("&#93;", "]")
                .replace("&#44;", ",")
                .replace("&amp;", "&");
    }

    private static String atText(Map<String, String> attrs, long selfId) {
        String qq = attrs.get("qq");
        if ("all".equals(qq)) {
            return "@全体成员";
        }
        if (qq != null && qq.equals(String.valueOf(selfId))) {
            return "@机器人";
        }
        String name = collapse(attrs.get("name"));
        return "@" + (StringUtils.isBlank(name) ? "群友" : name);
    }

    private static String facePlaceholder(String raw) {
        if (StringUtils.isBlank(raw)) {
            return "[表情]";
        }
        try {
            JSONObject object = JSONObject.parseObject(raw);
            String faceText = object == null ? null : object.getString("faceText");
            if (StringUtils.isNotBlank(faceText)) {
                String text = faceText.trim();
                while (text.startsWith("/")) {
                    text = text.substring(1);
                }
                text = collapse(text);
                if (StringUtils.isNotBlank(text)) {
                    return "[表情:" + limit(text, 10) + "]";
                }
            }
        } catch (Exception ignored) {
            // raw 不是合法 JSON 时降级为通用表情占位
        }
        return "[表情]";
    }

    private static String jsonCardText(String data) {
        if (StringUtils.isBlank(data)) {
            return "[卡片消息]";
        }
        String json = data.trim();
        if (json.contains("%")) {
            try {
                json = URLDecoder.decode(json, StandardCharsets.UTF_8);
            } catch (Exception ignored) {
                // 保留原字符串继续尝试解析
            }
        }
        JSONObject root;
        try {
            root = JSONObject.parseObject(json);
        } catch (Exception e) {
            return "[卡片消息]";
        }
        if (root == null) {
            return "[卡片消息]";
        }

        String title = null;
        String desc = null;
        JSONObject meta = safeObject(root, "meta");
        if (meta != null) {
            for (String key : List.of("detail_1", "news", "music", "video", "detail")) {
                JSONObject item = safeObject(meta, key);
                if (item == null) {
                    continue;
                }
                title = firstNonBlank(title, item.getString("title"));
                desc = firstNonBlank(desc, item.getString("desc"));
            }
        }
        title = firstNonBlank(title, root.getString("title"), root.getString("prompt"));
        desc = firstNonBlank(desc, root.getString("desc"));

        String summary = joinCardText(title, desc);
        if (StringUtils.isBlank(summary)) {
            return "[卡片消息]";
        }
        summary = summary.replace('[', ' ').replace(']', ' ');
        summary = collapse(summary);
        if (StringUtils.isBlank(summary)) {
            return "[卡片消息]";
        }
        return "[卡片消息：" + limit(summary, CARD_SUMMARY_MAX) + "]";
    }

    private static JSONObject safeObject(JSONObject parent, String key) {
        try {
            return parent.getJSONObject(key);
        } catch (Exception e) {
            return null;
        }
    }

    private static String joinCardText(String title, String desc) {
        String cleanTitle = cleanCardPart(title);
        String cleanDesc = cleanCardPart(desc);
        if (StringUtils.isBlank(cleanTitle)) {
            return cleanDesc;
        }
        if (StringUtils.isBlank(cleanDesc) || cleanTitle.equals(cleanDesc)) {
            return cleanTitle;
        }
        return cleanTitle + " - " + cleanDesc;
    }

    private static String cleanCardPart(String text) {
        if (StringUtils.isBlank(text)) {
            return "";
        }
        return collapse(URL_PATTERN.matcher(text).replaceAll(" "));
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (StringUtils.isNotBlank(value)) {
                return value;
            }
        }
        return null;
    }

    private static String collapse(String text) {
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
}
