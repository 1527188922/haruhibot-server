package com.haruhi.botserver.features.torrent.model;

import lombok.Data;

/**
 * 各bt搜索站点统一后的单条结果
 */
@Data
public class TorrentItem {

    private String title;
    private String description;
    private String coverUrl;
    /**
     * 详情页链接
     */
    private String detailUrl;
    /**
     * 磁力链接，有值时优先展示且不再展示详情页地址
     */
    private String magnetUrl;
}
