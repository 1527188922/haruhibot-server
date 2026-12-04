package com.haruhi.botserver.infrastructure.logging;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.haruhi.botserver.integration.onebot.model.event.BaseEvent;
import com.haruhi.botserver.shared.context.EventContext;

/**
 * 日志中的上报事件上下文转换器。
 *
 * <p>群聊输出 {@code [GID:123][UID:456]}，私聊只输出 {@code [UID:456]}，
 * 非事件线程输出空串。日志文件只输出群号/QQ，rawMsg 仅由 dblog 记录。</p>
 */
public class UserContextConverter extends ClassicConverter {

    @Override
    public String convert(ILoggingEvent event) {
        BaseEvent source = EventContext.get();
        if (source == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        if (source.getGroupId() != null) {
            builder.append(" [GID:").append(source.getGroupId()).append(']');
        }
        if (source.getUserId() != null) {
            builder.append(" [UID:").append(source.getUserId()).append(']');
        }
        return builder.toString();
    }
}
