package com.haruhi.botserver.features.jmcomic.util;

import org.apache.commons.lang3.StringUtils;

import java.util.Locale;

/**
 * JM接口失败提示的统一加工。
 * <p>
 * JM正常返回 {@code {"data":"..."}} 形态的JSON，但实际会遇到两类"非JSON"的响应：
 * <ul>
 *     <li>站点被Cloudflare挡下，直接返回一整页HTML（如 {@code 502 Bad gateway}）；</li>
 *     <li>JM后端过载，返回纯文本 {@code Could not connect to mysql! Please check your database settings!}。</li>
 * </ul>
 * 这些原文动辄几KB，之前被拼进异常信息后直接下发到QQ消息和管理端提示，既难看也没信息量。
 * 这里统一把它们折叠成一句「XX异常，请稍后重试」，原文只写日志。
 */
public final class JmFailMessages {

    /**
     * 下发到消息里的失败提示最大长度，超出截断并补省略号。
     * 兜底场景（第三方库/文件系统的原始异常文案）可能很长，不能整段塞给用户。
     */
    private static final int MAX_LENGTH = 60;

    private static final String RETRY_HINT = "，请稍后重试";
    private static final String UNKNOWN = "JM服务器响应异常" + RETRY_HINT;

    private JmFailMessages() {
    }

    /**
     * 判断接口响应体是不是"非JSON的异常内容"，并给出简短提示。
     *
     * @param body 接口响应原文
     * @return 简短提示；如果响应体看起来就是JSON（说明异常另有所在），返回 {@code null}
     */
    public static String abnormalBody(String body) {
        if (StringUtils.isBlank(body)) {
            return "JM服务器无响应" + RETRY_HINT;
        }
        String trimmed = body.trim();
        // 正常的JSON对象/数组不做折叠，交给后续解析去暴露真正的问题
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("could not connect to mysql") || lower.contains("database settings")) {
            return "JM服务器繁忙（上游数据库连接失败）" + RETRY_HINT;
        }
        if (trimmed.startsWith("<") || lower.contains("<html") || lower.contains("bad gateway")
                || lower.contains("cloudflare")) {
            return "JM服务器网关异常" + RETRY_HINT;
        }
        return "JM服务器返回异常内容" + RETRY_HINT;
    }

    /**
     * 响应体解析失败时的提示：非JSON响应按 {@link #abnormalBody(String)} 折叠，
     * JSON本身损坏（字段缺失、结构变化等）则统一一句"响应格式异常"。
     *
     * @param body 接口响应原文
     * @return 一定非空的简短提示
     */
    public static String parseFail(String body) {
        return StringUtils.defaultIfBlank(abnormalBody(body), UNKNOWN);
    }

    /**
     * 异常信息的截断：原始异常文案可能很长（甚至包含响应原文），下发前统一裁剪。
     *
     * @param message  原始异常信息，可为空
     * @param fallback 信息为空时的兜底文案
     * @return 不超过 {@link #MAX_LENGTH} 的提示，不会返回空串
     */
    public static String abbreviate(String message, String fallback) {
        String text = StringUtils.trimToEmpty(message);
        if (text.isEmpty()) {
            return fallbackOf(fallback);
        }
        return text.length() <= MAX_LENGTH ? text : text.substring(0, MAX_LENGTH) + "…";
    }

    private static String fallbackOf(String fallback) {
        return StringUtils.isBlank(fallback) ? UNKNOWN : fallback;
    }
}
