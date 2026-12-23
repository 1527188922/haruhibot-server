package com.haruhi.botserver.features.xparse.handler;

import com.haruhi.botserver.features.xparse.model.TweetParseResult;

import java.nio.file.Path;
import java.time.Duration;

/**
 * 推文解析站点适配器
 * <p>
 * 每个站点自行处理传入的推文链接：解析出统一结果，并负责该站点媒体的下载方式
 */
public interface TweetParseProvider {

    /**
     * HTTP 超时（解析接口请求与媒体下载共用）
     */
    Duration TIMEOUT = Duration.ofMinutes(20);

    /**
     * 单个媒体下载大小上限
     */
    long MAX_MEDIA_BYTES = 300L * 1024 * 1024;

    TweetParseSiteType type();

    /**
     * 解析推文链接，入参为消息中提取出的原始链接，由提供者自行处理
     *
     * @param tweetUrl 推文原始链接
     * @return 解析结果（文本 + 媒体列表）
     */
    TweetParseResult parse(String tweetUrl);

    /**
     * 下载该站点解析出的媒体地址到本地文件，失败或超过大小上限返回 false
     *
     * @param url    媒体下载地址
     * @param target 目标文件
     */
    boolean download(String url, Path target);
}
