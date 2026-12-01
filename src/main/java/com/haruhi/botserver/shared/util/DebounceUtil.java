package com.haruhi.botserver.shared.util;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 通用防抖工具
 * <p>
 * 以「命名空间 + key」为粒度，在窗口期内只放行第一条，其余丢弃。
 * 只做时间窗口判定，不关心业务语义：事件、消息、任务、外部回调都可以直接复用。
 * 调用方自行决定 key 的组成，窗口内 key 相同即视为重复。
 */
@Slf4j
public final class DebounceUtil {

    /**
     * 防抖状态：key -> 窗口过期时间戳
     * 并发场景下必须使用原子操作判断，避免同一 key 的重复事件同时通过
     */
    private static final Cache<String, Long> DEBOUNCE_CACHE = Caffeine.newBuilder()
            .maximumSize(10000)
            .expireAfterWrite(10, TimeUnit.MINUTES)
            .build();

    private DebounceUtil() {
    }

    /**
     * 判断本次调用是否处于防抖窗口内
     *
     * @param key          业务唯一键，需由调用方保证同一业务内可区分
     * @param windowMillis 防抖窗口（毫秒），小于等于0时不防抖
     * @return true 表示窗口内已存在同 key 调用，本次应丢弃；false 表示放行
     */
    public static boolean isDebounced(String key, long windowMillis) {
        return isDebounced(null, key, windowMillis);
    }

    /**
     * 判断本次调用是否处于防抖窗口内
     *
     * @param namespace    业务命名空间，用于隔离不同业务下的同名 key，可为空
     * @param key          业务唯一键
     * @param windowMillis 防抖窗口（毫秒），小于等于0时不防抖
     * @return true 表示窗口内已存在同 key 调用，本次应丢弃；false 表示放行
     */
    public static boolean isDebounced(String namespace, String key, long windowMillis) {
        if (key == null || key.isEmpty() || windowMillis <= 0) {
            return false;
        }
        String cacheKey = (namespace == null || namespace.isEmpty()) ? key : namespace + ":" + key;
        long now = System.currentTimeMillis();
        AtomicBoolean debounced = new AtomicBoolean(true);
        DEBOUNCE_CACHE.asMap().compute(cacheKey, (k, expireAt) -> {
            if (expireAt != null && expireAt > now) {
                return expireAt;
            }
            debounced.set(false);
            return now + windowMillis;
        });
        return debounced.get();
    }

    /**
     * isDebounced 的语义反转，便于正向表达「放行」
     *
     * @return true 表示本次调用可以继续执行
     */
    public static boolean tryAcquire(String key, long windowMillis) {
        return !isDebounced(key, windowMillis);
    }

    /**
     * isDebounced 的语义反转，便于正向表达「放行」
     *
     * @return true 表示本次调用可以继续执行
     */
    public static boolean tryAcquire(String namespace, String key, long windowMillis) {
        return !isDebounced(namespace, key, windowMillis);
    }
}
