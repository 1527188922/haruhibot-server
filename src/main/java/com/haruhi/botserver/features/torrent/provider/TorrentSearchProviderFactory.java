package com.haruhi.botserver.features.torrent.provider;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * bt搜索站点提供者工厂
 */
@Component
public class TorrentSearchProviderFactory {

    private final List<TorrentSearchProvider> providers;

    public TorrentSearchProviderFactory(List<TorrentSearchProvider> providers) {
        this.providers = providers;
    }

    public List<TorrentSearchProvider> getProviders() {
        return providers;
    }
}
