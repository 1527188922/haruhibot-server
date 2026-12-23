package com.haruhi.botserver.features.xparse.model;

/**
 * 推文媒体项
 *
 * @param type        媒体类型
 * @param downloadUrl 实际下载地址（解析站点提供的下载链接，服务器可直接访问）
 * @param sourceUrl   从下载 token 中解出的原始媒体地址（仅用于判定类型与记录日志，不用于下载）
 * @param filename    下载 token 中的文件名，用于推断落盘后缀
 */
public record TweetMedia(TweetMediaType type, String downloadUrl, String sourceUrl, String filename) {
}
