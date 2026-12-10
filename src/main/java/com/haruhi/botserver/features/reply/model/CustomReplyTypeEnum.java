package com.haruhi.botserver.features.reply.model;

import com.haruhi.botserver.integration.onebot.model.MessageHolderTypeEnum;
import org.apache.commons.lang3.StringUtils;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * 自定义回复支持的消息类型
 * <p>
 * 存库取值（{@code t_custom_reply.cq_type}）为枚举名，与 {@link MessageHolderTypeEnum} 的取值一致；
 * 这里是唯一的一份白名单，bot 端发送与管理端校验都用它，新增类型只改这里。
 */
public enum CustomReplyTypeEnum {

    text(MessageHolderTypeEnum.text, "文本"),
    image(MessageHolderTypeEnum.image, "图片"),
    video(MessageHolderTypeEnum.video, "视频"),
    record(MessageHolderTypeEnum.record, "语音");

    private final MessageHolderTypeEnum holderType;
    private final String desc;

    CustomReplyTypeEnum(MessageHolderTypeEnum holderType, String desc) {
        this.holderType = holderType;
        this.desc = desc;
    }

    public MessageHolderTypeEnum getHolderType() {
        return holderType;
    }

    public String getDesc() {
        return desc;
    }

    /**
     * 解析 cq_type
     * <p>
     * 空值按 {@link #text} 处理：旧版本用 is_text 标记文本、没有写 cq_type，这些存量数据要能正常发送。
     *
     * @return 不支持的类型返回 null，由调用方决定是打日志还是提示用户
     */
    public static CustomReplyTypeEnum parse(String cqType) {
        if (StringUtils.isBlank(cqType)) {
            return text;
        }
        String value = cqType.trim();
        return Arrays.stream(values())
                .filter(type -> type.name().equalsIgnoreCase(value))
                .findFirst()
                .orElse(null);
    }

    /**
     * 支持的类型名，用于错误提示
     */
    public static String names() {
        return Arrays.stream(values()).map(Enum::name).collect(Collectors.joining("/"));
    }
}
