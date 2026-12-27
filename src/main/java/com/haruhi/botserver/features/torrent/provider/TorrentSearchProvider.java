package com.haruhi.botserver.features.torrent.provider;

import com.haruhi.botserver.features.torrent.model.TorrentSearchResult;
import com.haruhi.botserver.features.torrent.model.TorrentSort;

/**
 * bt搜索站点提供者
 */
public interface TorrentSearchProvider {

    /**
     * 站点展示名称
     */
    String name();

    /**
     * 未指定排序方式时使用的默认排序
     */
    TorrentSort defaultSort();

    /**
     * 将统一的排序方式映射为站点自己的排序参数值
     *
     * @param sort 统一排序方式
     * @return 站点排序参数值，null表示该站点不支持排序或使用站点默认排序
     */
    String mapSort(TorrentSort sort);

    /**
     * 执行搜索，异常写入结果对象的exception字段，不向外抛出
     *
     * @param keyword 搜索关键词
     * @param sort    实际使用的排序方式
     * @param page    页码，从1开始
     * @return 搜索结果
     */
    TorrentSearchResult search(String keyword, TorrentSort sort, int page);
}
