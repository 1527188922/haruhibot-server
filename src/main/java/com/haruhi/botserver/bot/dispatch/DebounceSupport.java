package com.haruhi.botserver.bot.dispatch;

import com.haruhi.botserver.bot.handler.DebounceParam;
import com.haruhi.botserver.bot.handler.IDebounceable;
import com.haruhi.botserver.shared.util.DebounceUtil;
import org.springframework.stereotype.Component;

/**
 * 事件防抖支持
 * 与 postType 无关，任意分发器均可复用；窗口内同一处理器、同一 key 的事件只放行第一条。
 * 只负责把处理器事件转换成防抖参数，具体判定由 {@link DebounceUtil} 完成。
 */
@Component
public class DebounceSupport {

    /**
     * 判断本次事件是否应被防抖丢弃
     * 处理器未实现 IDebounceable，或 debounceParam 返回 null 时，一律放行
     *
     * @param handler 处理器实例
     * @param event   本次事件
     * @return true 表示处于防抖窗口内，应丢弃；false 表示放行
     */
    public <T> boolean isDebounced(Object handler, T event) {
        return isDebounced(handler, event, null);
    }
    /**
     * 判断本次事件是否应被防抖丢弃，并允许追加一个业务维度到防抖key末尾
     * 适用于同一事件在不同连接/上下文下不应互相压制的场景，例如元事件按连接会话隔离
     *
     * @param handler   处理器实例
     * @param event     本次事件
     * @param keySuffix 追加到缓存key末尾的额外维度，可为空
     * @return true 表示处于防抖窗口内，应丢弃；false 表示放行
     */
    @SuppressWarnings("unchecked")
    public <T> boolean isDebounced(Object handler, T event, String keySuffix) {
        if (!(handler instanceof IDebounceable<?> debounceable)) {
            return false;
        }
        DebounceParam param = ((IDebounceable<T>) debounceable).debounceParam(event);
        if (param == null) {
            return false;
        }
        String key = keySuffix == null || keySuffix.isEmpty()
                ? param.getKey()
                : param.getKey() + ":" + keySuffix;
        return DebounceUtil.isDebounced(handler.getClass().getName(), key, param.getWindowMillis());
    }
}
