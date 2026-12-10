package com.haruhi.botserver.bot.flow;

import java.util.concurrent.TimeUnit;

/**
 * 流程级配置，不可变，用链式方法派生新实例。
 * <pre>
 * FlowOptions.defaults()
 *     .ttl(30, TimeUnit.SECONDS)
 *     .scope(SessionScope.USER)
 *     .unmatched(UnmatchedPolicy.FALLBACK_ROOT)
 *     .failPolicy(FailPolicy.CONSUMED)
 *     .concurrency(ConcurrencyMode.NONE);
 * </pre>
 *
 * @param ttl         会话闲置过期时间
 * @param ttlUnit     过期时间单位
 * @param maxSessions 单个流程最多同时保留多少会话，防止异常刷屏把内存吃满
 * @param scope       会话作用域
 * @param concurrency 并发策略
 * @param unmatched   本层未匹配时的会话处理
 * @param failPolicy  节点动作抛异常时的处理
 */
public record FlowOptions(long ttl, TimeUnit ttlUnit, int maxSessions, SessionScope scope,
                          ConcurrencyMode concurrency, UnmatchedPolicy unmatched, FailPolicy failPolicy) {

    private static final long DEFAULT_TTL_SECONDS = 30L;
    private static final int DEFAULT_MAX_SESSIONS = 5000;

    public FlowOptions {
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        if (ttlUnit == null) {
            throw new IllegalArgumentException("ttlUnit is null");
        }
        if (maxSessions <= 0) {
            throw new IllegalArgumentException("maxSessions must be positive");
        }
        scope = scope == null ? SessionScope.USER : scope;
        concurrency = concurrency == null ? ConcurrencyMode.NONE : concurrency;
        unmatched = unmatched == null ? UnmatchedPolicy.KEEP_SESSION : unmatched;
        failPolicy = failPolicy == null ? FailPolicy.SWALLOW_AS_NOT_MATCHED : failPolicy;
    }

    /**
     * 默认配置：30 秒闲置过期、按人隔离、不加锁、未匹配保持会话、异常按未匹配处理
     */
    public static FlowOptions defaults() {
        return new FlowOptions(DEFAULT_TTL_SECONDS, TimeUnit.SECONDS, DEFAULT_MAX_SESSIONS,
                SessionScope.USER, ConcurrencyMode.NONE, UnmatchedPolicy.KEEP_SESSION,
                FailPolicy.SWALLOW_AS_NOT_MATCHED);
    }

    public FlowOptions ttl(final long ttl, final TimeUnit unit) {
        return new FlowOptions(ttl, unit, maxSessions, scope, concurrency, unmatched, failPolicy);
    }

    public FlowOptions maxSessions(final int maxSessions) {
        return new FlowOptions(ttl, ttlUnit, maxSessions, scope, concurrency, unmatched, failPolicy);
    }

    public FlowOptions scope(final SessionScope scope) {
        return new FlowOptions(ttl, ttlUnit, maxSessions, scope, concurrency, unmatched, failPolicy);
    }

    public FlowOptions concurrency(final ConcurrencyMode concurrency) {
        return new FlowOptions(ttl, ttlUnit, maxSessions, scope, concurrency, unmatched, failPolicy);
    }

    public FlowOptions unmatched(final UnmatchedPolicy unmatched) {
        return new FlowOptions(ttl, ttlUnit, maxSessions, scope, concurrency, unmatched, failPolicy);
    }

    public FlowOptions failPolicy(final FailPolicy failPolicy) {
        return new FlowOptions(ttl, ttlUnit, maxSessions, scope, concurrency, unmatched, failPolicy);
    }
}
