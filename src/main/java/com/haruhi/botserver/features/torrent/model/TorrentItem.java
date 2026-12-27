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
    private String detailUrl;
}
