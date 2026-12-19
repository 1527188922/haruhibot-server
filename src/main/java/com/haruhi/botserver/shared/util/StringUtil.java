package com.haruhi.botserver.shared.util;

import org.apache.commons.lang3.StringUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 字符串处理工具。
 */
public final class StringUtil {

    private StringUtil() {
    }

    /**
     * 替换字符串
     * 不区分大小写
     * @param str
     * @param oldStr
     * @param newStr
     * @return
     */
    public static String replaceIgnoreCase(String str, String oldStr, String newStr) {
        return str.replaceAll("(?i)" + Pattern.quote(oldStr), Matcher.quoteReplacement(newStr));
    }

    public static String substring(String str, int endIndex) {
        if (StringUtils.isEmpty(str) || endIndex <= 0) {
            return str;
        }
        return str.length() > endIndex ? str.substring(0, endIndex) : str;
    }

    /**
     * 是否至少存在一个可见字符。
     * 空白（含全角空格、不换行空格）、控制字符、格式字符（零宽空格 U+200B、BOM U+FEFF、方向标记等）都视为不可见。
     * <p>
     * 不能直接用 {@link StringUtils#isBlank}：它只认 {@link Character#isWhitespace}，
     * 零宽空格、BOM 等不可见字符会被当成可见内容。
     */
    public static boolean hasVisibleChar(String text) {
        if (StringUtils.isEmpty(text)) {
            return false;
        }
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isInvisibleChar(cp)) {
                continue;
            }
            return true;
        }
        return false;
    }

    /**
     * 是否为不可见字符。
     * 空白（含全角空格、不换行空格）、控制字符、格式字符（零宽空格 U+200B、BOM U+FEFF、方向标记等）都视为不可见。
     */
    public static boolean isInvisibleChar(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint) || Character.isISOControl(codePoint)
                || Character.getType(codePoint) == Character.FORMAT;
    }

    /**
     * 去掉字符串首尾连续的不可见字符。
     */
    public static String stripInvisible(String text) {
        if (StringUtils.isEmpty(text)) {
            return text;
        }
        int start = 0;
        int end = text.length();
        while (start < end) {
            int cp = text.codePointAt(start);
            if (!isInvisibleChar(cp)) {
                break;
            }
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = text.codePointBefore(end);
            if (!isInvisibleChar(cp)) {
                break;
            }
            end -= Character.charCount(cp);
        }
        return text.substring(start, end);
    }
}
