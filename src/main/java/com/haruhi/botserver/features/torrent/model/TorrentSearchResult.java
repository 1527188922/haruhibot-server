package com.haruhi.botserver.features.torrent.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 单个bt搜索站点的搜索结果
 */
@Data
public class TorrentSearchResult {

    private String providerName;
    private String keyword;
    private TorrentSort sort;
    private List<TorrentItem> items = new ArrayList<>();
    private Exception exception;
}
