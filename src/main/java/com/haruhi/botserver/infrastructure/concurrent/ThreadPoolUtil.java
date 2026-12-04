package com.haruhi.botserver.infrastructure.concurrent;

import com.haruhi.botserver.shared.context.EventContext;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;


@Slf4j
public class ThreadPoolUtil {

    /**
     * 包装后提交的任务会继承提交线程的上报事件上下文（群号/QQ/rawMsg）
     */
    @Getter
    private final static ExecutorService handleCommandPool = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor());

}
