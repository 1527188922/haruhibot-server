package com.haruhi.botserver.features.reply.model;

import org.apache.commons.lang3.StringUtils;

/**
 * 自定义回复触发时对 @ 的要求
 * <p>
 * 存库取值为枚举名：required / optional / atAny / forbidden
 */
public enum AtBotModeEnum {

    /**
     * 一定要 @机器人 才能触发（默认）
     */
    required("必须@机器人才能触发"),
    /**
     * @ 与不 @ 都能触发
     */
    optional("不需要@机器人，@与不@都能触发"),
    /**
     * 一定要 @ 某个人（@机器人、@别人、@全体都算），但不能是发送者自己
     * <p>
     * 用来表达「@张三 捏」这类必须先 @ 一个人再跟文本的回复；
     * 私聊没有 at 概念，仍然按纯文本处理。
     */
    atAny("必须@任意人才能触发（@机器人/@别人/@全体，不含自己）"),
    /**
     * 一定不能 @机器人，@了机器人就不触发
     * <p>
     * 判定按「消息里不能有任何 at 段」执行：这类回复只吃纯文本，
     * 和「@别人 的文本也不该触发」的直觉一致。
     */
    forbidden("一定不能@机器人触发");

    private final String desc;

    AtBotModeEnum(String desc) {
        this.desc = desc;
    }

    public String getDesc() {
        return desc;
    }

    /**
     * 空值、非法值统一按默认的 {@link #required} 处理
     */
    public static AtBotModeEnum getByCode(String code) {
        if (StringUtils.isBlank(code)) {
            return required;
        }
        String value = code.trim();
        for (AtBotModeEnum mode : values()) {
            if (mode.name().equalsIgnoreCase(value)) {
                return mode;
            }
        }
        return required;
    }

    /**
     * 归一成枚举名后落库
     * <p>
     * {@code atAny} 带大小写，不能像以前那样简单 {@code toLowerCase()} 再比对，
     * 否则库里会出现 {@code atany} 这种与枚举名不一致的取值。
     *
     * @param code 前端/接口传入的取值，大小写不敏感
     * @return 归一后的枚举名；空值或非法值返回 {@code null}
     */
    public static String canonical(String code) {
        if (StringUtils.isBlank(code)) {
            return null;
        }
        String value = code.trim();
        for (AtBotModeEnum mode : values()) {
            if (mode.name().equalsIgnoreCase(value)) {
                return mode.name();
            }
        }
        return null;
    }
}
