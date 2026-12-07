package com.haruhi.botserver.infrastructure.concurrent;

import lombok.extern.slf4j.Slf4j;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 按 key 串行化：同一个 key 互斥，不同 key 互不影响（锁粒度是 key 而不是整个方法）。
 * <p>
 * 纯静态工具类，不注册到 Spring 容器：静态方法里也能直接用，
 * 锁表是进程级的，多个调用方天然共享同一把锁。
 * <p>
 * 相比 {@code ConcurrentHashMap<String, Object> + synchronized} 的常见写法，这里做了两件事：
 * <ol>
 *     <li>引用计数：每个 key 的锁对象被「持有者 + 等待者」共同引用，只有最后一个释放时才从 map 中移除。
 *     否则会出现 A 释放时把锁摘掉、B 已经阻塞在旧锁上、C 又创建了新锁对象，
 *     结果 B 和 C 并发执行（并发保护失效）的经典问题；</li>
 *     <li>支持带超时的 {@link #tryAcquire}，防止持锁方卡死（例如下载连接不超时）时等待方永久阻塞。</li>
 * </ol>
 * 注意：拿到锁后要重新做一次幂等判断（例如「文件是否已存在」），因为等待期间可能已被其他线程处理完。
 */
@Slf4j
public final class KeyedLock {

    /**
     * 全局锁表，key -> 该 key 的锁对象
     */
    private static final ConcurrentHashMap<String, Entry> ENTRIES = new ConcurrentHashMap<>();

    private KeyedLock() {
    }

    /**
     * 单个 key 的锁对象，refCount 表示当前引用它的线程数（1 个持有者 + N 个等待者）
     */
    private static final class Entry {
        private final ReentrantLock lock = new ReentrantLock();
        /**
         * 只在 ConcurrentHashMap#compute 内部修改，由 compute 的原子性保证串行，因此无需 volatile
         */
        private int refCount;
    }

    /**
     * 阻塞获取锁，直到拿到为止。配合 try-with-resources 使用，保证释放
     */
    public static Handle acquire(String key) {
        Entry entry = retain(key);
        entry.lock.lock();
        return new Handle(key, entry);
    }

    /**
     * 带超时的获取锁
     *
     * @return 拿到锁返回 handle；超时或被中断返回 null（此时不会占用任何资源，调用方无需释放）
     */
    public static Handle tryAcquire(String key, long timeout, TimeUnit unit) {
        Entry entry = retain(key);
        boolean locked;
        try {
            locked = entry.lock.tryLock(timeout, unit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            locked = false;
        }
        if (!locked) {
            release(key, entry);
            return null;
        }
        return new Handle(key, entry);
    }

    /**
     * 当前仍有线程持有或等待的 key 数量，仅供排障/测试使用
     */
    public static int size() {
        return ENTRIES.size();
    }

    /**
     * 引用 +1，返回该 key 对应的锁对象。
     * <p>
     * 线程安全：整个「判断是否存在 → 创建 → refCount++」都在 {@link ConcurrentHashMap#compute} 里完成，
     * compute 对同一个 key 是原子的（内部对该 key 所在槽加锁），因此多个线程不会拿到两个不同的 Entry，
     * 也不会丢失自增
     */
    private static Entry retain(String key) {
        return ENTRIES.compute(key, (k, old) -> {
            Entry entry = Objects.isNull(old) ? new Entry() : old;
            entry.refCount++;
            return entry;
        });
    }

    /**
     * 引用 -1，减到 0 时（既没人持有也没人等待）移除条目，避免 map 无限增长
     */
    private static void release(String key, Entry entry) {
        ENTRIES.compute(key, (k, old) -> {
            if (old != entry) {
                // 理论上不会发生：只要 refCount > 0，条目就不会被移除
                log.warn("KeyedLock 释放时锁对象不一致，key:{}", key);
                return old;
            }
            return --old.refCount <= 0 ? null : old;
        });
    }

    /**
     * 锁句柄，close() 时解锁并释放引用计数
     */
    public static final class Handle implements AutoCloseable {

        private final String key;
        private final Entry entry;
        private boolean closed;

        private Handle(String key, Entry entry) {
            this.key = key;
            this.entry = entry;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                // 必须先 unlock 再减计数：计数归零前条目不会被移除，
                // 因此在 unlock 和 release 之间到来的线程仍然会拿到同一个锁对象
                entry.lock.unlock();
            } finally {
                release(key, entry);
            }
        }
    }
}
