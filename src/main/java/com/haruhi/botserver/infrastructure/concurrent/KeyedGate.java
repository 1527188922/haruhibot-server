package com.haruhi.botserver.infrastructure.concurrent;

import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 按 key 占位，抢不到立刻失败：同一个 key 任意时刻至多一个持有者，不同 key 之间互不影响。
 * <p>
 * 与 {@link KeyedLock} 的分工：
 * <ul>
 *     <li>{@link KeyedLock} = 「排队做完」：后来者愿意等，且等的价值在于复用前人的产物（建表、下载好的视频文件）；</li>
 *     <li>{@code KeyedGate} = 「占位拒绝」：后来者不该等（用户要一句即时反馈），重复做纯属浪费（导出Excel、生成词云）。</li>
 * </ul>
 * 与 {@link com.haruhi.botserver.shared.util.DebounceUtil} 的区别：防抖只管「时间窗口内丢弃重复事件」，
 * 与任务是否结束无关（窗口 2 秒，任务跑 30 秒，第 5 秒的请求照样放行）；本类管「任务没结束就一直拒绝」，
 * 任务一结束立刻可用。两者解决的问题不重叠，不要拿防抖当互斥用。
 * <p>
 * 两者可以叠加：B站下载就是 用 Gate 登记任务 + 用 Lock 写同一份文件。
 * <p>
 * 为什么不直接用 {@code KeyedLock.tryAcquire(key, 0, unit)}：正确性等价，但拒绝路径也要走一遍
 * retain/compute/release，且拿不到「谁在跑、跑了多久」，而拒绝时给用户的文案和排查日志都需要这些信息。
 * <p>
 * 实现要点（也是它比「Map + AtomicBoolean」可靠的全部原因）：
 * <ol>
 *     <li>登记用 {@link ConcurrentHashMap#putIfAbsent}，「判断是否空闲」和「写入占用」是一次原子操作，
 *     不存在「两个线程都读到 null 各自造一把锁」的窗口；</li>
 *     <li>释放用 {@link ConcurrentHashMap#remove(Object, Object)}，按引用删自己那一份，
 *     旧句柄重复关闭删不掉同 key 的新占用（ABA 免疫），也不会误解放别人的锁；</li>
 *     <li>因此不需要引用计数：快速失败没有等待者，就没有「等待者还握着旧锁对象」的问题，
 *     条目存活期 == 任务运行期，不需要额外清理，也不会无界增长。</li>
 * </ol>
 * <p>
 * 约定：持有者必须在任务结束时释放（用 {@link #run} / {@link #submit} 或 try-with-resources）；
 * 拿到占用后仍要重新判断一次业务状态，因为上一次占用可能刚好做完同一件事。
 */
@Slf4j
public final class KeyedGate {

    /**
     * 默认的「疑似卡死」告警阈值：占用超过这个时长后，再有请求被拒时打一次 WARN
     */
    public static final Duration DEFAULT_WARN_AFTER = Duration.ofMinutes(10);

    /**
     * 当前占用登记表：key -> 占用凭据，条目随持有者结束而删除
     */
    private static final ConcurrentHashMap<String, Lease> ACTIVE = new ConcurrentHashMap<>();

    /**
     * 累计被拒次数，仅供排障与面板展示
     */
    private static final AtomicLong REJECTED = new AtomicLong();

    private KeyedGate() {
    }

    /**
     * 尝试占位，抢不到立刻返回 null（不阻塞、不排队、不睡眠）
     *
     * @param key  业务唯一键，建议用 {@link com.haruhi.botserver.shared.util.LockKeys} 拼装
     * @param name 占用者展示名（出现在日志与快照里，方便排查谁卡住了）
     * @return 抢到返回句柄，必须 close；没抢到返回 null
     */
    public static Handle tryEnter(String key, String name) {
        return tryEnter(key, name, DEFAULT_WARN_AFTER);
    }

    /**
     * 同 {@link #tryEnter(String, String)}，可自定义卡死告警阈值
     */
    public static Handle tryEnter(String key, String name, Duration warnAfter) {
        requireKey(key);
        // 快路径：拒绝是高频路径（用户连点/刷屏），这里只做一次 get，不分配对象。
        // 它可能「误放行」，但下面的 putIfAbsent 会拦住，不会「误拒绝」。
        if (ACTIVE.containsKey(key)) {
            onReject(key, name);
            return null;
        }
        Lease lease = new Lease(key, name, warnAfter);
        if (ACTIVE.putIfAbsent(key, lease) != null) {
            onReject(key, name);
            return null;
        }
        return new Handle(lease);
    }

    /**
     * 同步执行：抢到就在当前线程跑，抢不到执行 onBusy 并返回 false
     *
     * @param onBusy 抢不到时的反馈动作，可为 null（表示静默跳过）
     */
    public static boolean run(String key, String name, Runnable onBusy, Runnable body) {
        return run(key, name, DEFAULT_WARN_AFTER, onBusy, body);
    }

    /**
     * 同 {@link #run(String, String, Runnable, Runnable)}，可自定义卡死告警阈值
     */
    public static boolean run(String key, String name, Duration warnAfter, Runnable onBusy, Runnable body) {
        Objects.requireNonNull(body, "body");
        Handle handle = tryEnter(key, name, warnAfter);
        if (handle == null) {
            if (Objects.nonNull(onBusy)) {
                onBusy.run();
            }
            return false;
        }
        try (handle) {
            body.run();
        }
        return true;
    }

    /**
     * 交给后台线程执行：抢到立刻派发并返回 true，调用方（消息处理线程）立即返回
     *
     * @param onBusy 抢不到时的反馈动作，可为 null（表示静默跳过）
     */
    public static boolean submit(String key, String name, Runnable onBusy, Runnable body) {
        return submit(key, name, DEFAULT_WARN_AFTER, onBusy, body);
    }

    /**
     * 同 {@link #submit(String, String, Runnable, Runnable)}，可自定义卡死告警阈值
     * <p>
     * body 建议自行 try/catch：它通常还要给用户回一条失败消息。这里只兜底记 ERROR，不向外抛。
     */
    public static boolean submit(String key, String name, Duration warnAfter, Runnable onBusy, Runnable body) {
        Objects.requireNonNull(body, "body");
        Handle handle = tryEnter(key, name, warnAfter);
        if (handle == null) {
            if (Objects.nonNull(onBusy)) {
                onBusy.run();
            }
            return false;
        }
        try {
            ThreadPoolUtil.getHandleCommandPool().execute(() -> {
                try (handle) {
                    body.run();
                } catch (Exception e) {
                    log.error("KeyedGate 任务执行异常 key:{} name:{}", key, name, e);
                }
            });
            return true;
        } catch (RuntimeException e) {
            // 派发失败（线程池关闭/拒绝）必须回滚占用，否则该 key 永久被占
            handle.close();
            throw e;
        }
    }

    /**
     * 当前被占用的 key 数量，仅供排障/测试使用
     */
    public static int size() {
        return ACTIVE.size();
    }

    /**
     * 累计被拒次数，仅供排障/测试使用
     */
    public static long rejectedTotal() {
        return REJECTED.get();
    }

    /**
     * 当前占用快照，供「运行中任务」面板与排障使用。
     * <p>
     * 刻意不提供「按 key 的拒绝计数」：那会引入一个新的无界 map，
     * 而它要提供的信息已经由拒绝日志（含持有者与已跑时长）和 {@code stuck} 标记覆盖。
     */
    public static List<LeaseInfo> snapshot() {
        List<LeaseInfo> result = new ArrayList<>(ACTIVE.size());
        for (Lease lease : ACTIVE.values()) {
            long elapsed = lease.elapsedMillis();
            result.add(new LeaseInfo(lease.key, lease.name, elapsed, lease.threadName,
                    elapsed >= lease.warnAfter.toMillis()));
        }
        return result;
    }

    /**
     * 让 key 对应的 {@link Handle} 失效
     */
    private static void release(Lease lease) {
        // 幂等：重复 close、异常路径与 finally 双关都只会真正移除一次
        if (!lease.released.compareAndSet(false, true)) {
            return;
        }
        if (!ACTIVE.remove(lease.key, lease)) {
            log.warn("KeyedGate 释放时条目已不存在 key:{} name:{}", lease.key, lease.name);
        }
    }

    /**
     * 被拒时记录一次：占用已超阈值则告警（每个占用只报一次），否则只在 debug 里留痕
     */
    private static void onReject(String key, String name) {
        REJECTED.incrementAndGet();
        Lease holder = ACTIVE.get(key);
        if (Objects.isNull(holder)) {
            // 恰好在这一刻释放了：本次虽被拒，但已无人持有，不必误导排查
            return;
        }
        long elapsed = holder.elapsedMillis();
        if (elapsed >= holder.warnAfter.toMillis() && holder.warned.compareAndSet(false, true)) {
            log.warn("KeyedGate 占用疑似卡死 key:{} 持有者:{} 已跑:{}ms 本次请求:{} 被拒",
                    key, holder.name, elapsed, name);
            return;
        }
        if (log.isDebugEnabled()) {
            log.debug("KeyedGate 占用中 key:{} 持有者:{} 已跑:{}ms 本次请求:{} 被拒",
                    key, holder.name, elapsed, name);
        }
    }

    private static void requireKey(String key) {
        if (Objects.isNull(key) || key.isBlank()) {
            throw new IllegalArgumentException("KeyedGate 的 key 不能为空");
        }
    }

    /**
     * 占用凭据：持有者身份 + 开始时间 + 唯一性。不重写 equals，释放时的 remove(key, lease) 即按引用比较
     */
    private static final class Lease {

        private final String key;
        private final String name;
        private final String threadName;
        private final long startNanos;
        private final Duration warnAfter;
        private final AtomicBoolean released = new AtomicBoolean();
        private final AtomicBoolean warned = new AtomicBoolean();

        private Lease(String key, String name, Duration warnAfter) {
            this.key = key;
            this.name = Objects.isNull(name) || name.isBlank() ? "-" : name;
            this.threadName = Thread.currentThread().getName();
            this.startNanos = System.nanoTime();
            this.warnAfter = Objects.isNull(warnAfter) ? DEFAULT_WARN_AFTER : warnAfter;
        }

        private long elapsedMillis() {
            // 用 nanoTime 算耗时：不可受系统时间调整影响
            return (System.nanoTime() - startNanos) / 1_000_000L;
        }

        @Override
        public String toString() {
            return "Lease{key=" + key + ", name=" + name + ", thread=" + threadName + "}";
        }
    }

    /**
     * 占用快照条目，供面板/日志展示
     */
    public record LeaseInfo(String key, String name, long elapsedMillis, String threadName, boolean stuck) {
    }

    /**
     * 占用句柄，close 时释放。即使重复 close 也安全
     */
    public static final class Handle implements AutoCloseable {

        private final Lease lease;

        private Handle(Lease lease) {
            this.lease = lease;
        }

        public String key() {
            return lease.key;
        }

        public long elapsedMillis() {
            return lease.elapsedMillis();
        }

        @Override
        public void close() {
            release(lease);
        }
    }
}
