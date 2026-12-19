package com.haruhi.botserver.shared.util;

import org.apache.commons.lang3.StringUtils;

/**
 * 链接校验工具。
 */
public final class LinkUtil {

    private LinkUtil() {
    }

    /**
     * 判断字符串是否为磁力链接
     */
    public static boolean isValidMagnetLink(String input) {
        if (StringUtils.isBlank(input)) {
            return false;
        }

        return input.startsWith("magnet:?xt=urn:btih:") && !input.contains("\n") && !input.contains("\r");
    }
}
