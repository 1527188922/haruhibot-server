package com.haruhi.botserver.features.reply.model;

import org.apache.commons.lang3.StringUtils;

/**
 * 自定义回复触发时对 @机器人 的要求
 * <p>
 * 存库取值为枚举名：required / optional / forbidden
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
     * 一定不能 @机器人，@了机器人就不触发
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
}
