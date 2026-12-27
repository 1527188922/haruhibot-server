package com.haruhi.botserver.features.torrent.model;

import lombok.Getter;

import java.util.Arrays;

/**
 * bt搜索支持的排序方式，命令输入只允许这几种
 */
@Getter
public enum TorrentSort {

    TIME("时间"),
    SIZE("大小"),
    RELEVANCE("相关度"),
    HOT("热门");

    private final String label;

    TorrentSort(String label) {
        this.label = label;
    }

    public static String[] labels() {
        return Arrays.stream(values()).map(TorrentSort::getLabel).toArray(String[]::new);
    }

    public static TorrentSort fromLabel(String label) {
        if (label == null) {
            return null;
        }
        String trimmed = label.trim();
        for (TorrentSort sort : values()) {
            if (sort.label.equals(trimmed)) {
                return sort;
            }
        }
        return null;
    }
}
