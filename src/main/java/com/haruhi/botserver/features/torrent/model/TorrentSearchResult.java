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
    /**
     * 站点返回的总页数，null表示该站点未提供分页信息
     */
    private Integer totalPages;
    private List<TorrentItem> items = new ArrayList<>();
    private Exception exception;
}
