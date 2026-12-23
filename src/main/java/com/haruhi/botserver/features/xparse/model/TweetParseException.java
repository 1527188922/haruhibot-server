package com.haruhi.botserver.features.xparse.model;

/**
 * 推文解析失败异常，message 用于日志与提示
 */
public class TweetParseException extends RuntimeException {

    public TweetParseException(String message) {
        super(message);
    }

    public TweetParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
