package com.haruhi.botserver.shared.util;

import org.apache.commons.lang3.StringUtils;

/**
 * 链接校验工具。
 */
public final class LinkUtil {

    private LinkUtil() {
    }

    private static final String MAGNET_PREFIX = "magnet:?xt=urn:btih:";

    /**
     * 判断字符串是否为磁力链接。
     * 忽略首尾的空格和不可见字符，前缀匹配不区分大小写，链接内部不能包含不可见字符。
     */
    public static boolean isValidMagnetLink(String input) {
        if (StringUtils.isBlank(input)) {
            return false;
        }
        String link = StringUtil.stripInvisible(input);
        if (!link.regionMatches(true, 0, MAGNET_PREFIX, 0, MAGNET_PREFIX.length())) {
            return false;
        }
        for (int i = MAGNET_PREFIX.length(); i < link.length(); ) {
            int cp = link.codePointAt(i);
            if (StringUtil.isInvisibleChar(cp)) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }
}
