package com.haruhi.botserver.shared.context;

import com.haruhi.botserver.integration.onebot.model.event.BaseEvent;

import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 当前线程处理的上报事件上下文。
 *
 * <p>保存本次上报的 {@link BaseEvent}，业务代码、日志格式（群号/QQ）和 dblog（原始payload）都可以直接读取。
 * 事件对象约定为只读，rawMsg 在 EventRouter 中回填后不再修改。</p>
 *
 * <p>MDC 只能存字符串，无法保存事件对象，因此使用 ThreadLocal；
 * 虚拟线程不会继承父线程的 ThreadLocal，异步任务必须在提交时通过 {@link #wrap} 传递事件引用。</p>
 */
public final class EventContext {

    private static final ThreadLocal<BaseEvent> HOLDER = new ThreadLocal<>();

    private EventContext() {
    }

    public static void set(BaseEvent event) {
        if (event == null) {
            HOLDER.remove();
        } else {
            HOLDER.set(event);
        }
    }

    public static BaseEvent get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }

    /**
     * 捕获当前线程的事件引用，用于跨线程传递
     */
    public static BaseEvent capture() {
        return HOLDER.get();
    }

    /**
     * 临时切换上下文的作用域，close() 时还原切换前的值。
     * 适合只在一段代码内需要事件上下文、又不想引入 lambda 的场景，保证日志调用方类名/方法名不变。
     */
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * 切换到指定事件上下文，返回的作用域关闭时自动还原
     * 用法：try (EventContext.Scope ignored = EventContext.open(event)) { ... }
     */
    public static Scope open(BaseEvent event) {
        BaseEvent previous = HOLDER.get();
        set(event);
        return () -> set(previous);
    }

    public static void runWith(BaseEvent event, Runnable runnable) {
        try (Scope ignored = open(event)) {
            runnable.run();
        }
    }

    public static <T> T callWith(BaseEvent event, Supplier<T> supplier) {
        try (Scope ignored = open(event)) {
            return supplier.get();
        }
    }

    /**
     * 包装任务：提交时捕获事件引用，执行时恢复，结束后还原执行线程原有上下文
     */
    public static Runnable wrap(Runnable task) {
        BaseEvent event = capture();
        return () -> runWith(event, task);
    }

    /**
     * 包装线程池：所有通过 execute/submit/invoke 提交的任务都会带上提交时的事件上下文
     */
    public static ExecutorService wrap(ExecutorService executor) {
        return new ContextExecutorService(executor);
    }

    private static final class ContextExecutorService extends AbstractExecutorService {

        private final ExecutorService delegate;

        private ContextExecutorService(ExecutorService delegate) {
            this.delegate = delegate;
        }

        /**
         * AbstractExecutorService 的 submit/invokeAll/invokeAny 最终都会回调 execute，
         * 这里只需包装 execute 即可覆盖所有提交方式
         */
        @Override
        public void execute(Runnable command) {
            delegate.execute(wrap(command));
        }

        @Override
        public void shutdown() {
            delegate.shutdown();
        }

        @Override
        public List<Runnable> shutdownNow() {
            return delegate.shutdownNow();
        }

        @Override
        public boolean isShutdown() {
            return delegate.isShutdown();
        }

        @Override
        public boolean isTerminated() {
            return delegate.isTerminated();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
            return delegate.awaitTermination(timeout, unit);
        }
    }
}
