package com.haruhi.botserver.bot.handler;

import com.haruhi.botserver.integration.onebot.model.event.MetaEvent;

/**
 * 可防抖的元事件处理类
 * 防抖语义：窗口内同一 key 只处理第一条元事件，后续重复事件由 MetaEventDispatcher 直接丢弃
 */
public interface IDebounceableMetaEventHandler extends IMetaEventHandler, IDebounceable<MetaEvent> {
}
