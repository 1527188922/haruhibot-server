package com.haruhi.botserver.shared.util;

import java.util.UUID;

/**
 * 唯一标识生成工具。
 */
public final class IdUtil {

    private IdUtil() {
    }

    /**
     * 生成不带横线的 32 位 UUID
     */
    public static String uuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
