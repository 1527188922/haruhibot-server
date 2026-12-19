package com.haruhi.botserver.shared.util;

import java.util.Random;

/**
 * 随机数工具。
 */
public final class RandomUtil {

    private static Random random;

    private RandomUtil() {
    }

    public static Random getRandomInstance() {
        if (random != null) {
            return random;
        }
        synchronized (RandomUtil.class) {
            if (random != null) {
                return random;
            }
            random = new Random();
            return random;
        }
    }

    public static int randomInt(int start, int end) {
        return getRandomInstance().nextInt(end - start + 1) + start;
    }
}
