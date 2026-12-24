package com.haruhi.botserver.features.weibo.model;

/**
 * 微博媒体项
 *
 * @param type     媒体类型
 * @param url      已按画质选出的媒体地址
 * @param filename 媒体文件名，用于推断落盘后缀
 */
public record WeiboMedia(WeiboMediaType type, String url, String filename) {
}
