package com.haruhi.botserver.features.weibo.model;

/**
 * 微博解析失败异常，message 用于日志与提示
 */
public class WeiboParseException extends RuntimeException {

    public WeiboParseException(String message) {
        super(message);
    }

    public WeiboParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
