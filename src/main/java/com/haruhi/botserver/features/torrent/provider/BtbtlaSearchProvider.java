package com.haruhi.botserver.features.torrent.provider;

import cn.hutool.core.text.StrFormatter;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.torrent.model.TorrentItem;
import com.haruhi.botserver.features.torrent.model.TorrentSearchResult;
import com.haruhi.botserver.features.torrent.model.TorrentSort;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * bt影视站点搜索提供者
 */
@Slf4j
@Component
public class BtbtlaSearchProvider implements TorrentSearchProvider {

    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36 Edg/141.0.0.0";
    private static final int TIMEOUT = 10 * 1000;

    @Override
    public String name() {
        return "bt影视";
    }

    @Override
    public TorrentSort defaultSort() {
        return TorrentSort.RELEVANCE;
    }

    @Override
    public String mapSort(TorrentSort sort) {
        // 站点搜索不支持排序参数
        return null;
    }

    @Override
    public TorrentSearchResult search(String keyword, TorrentSort sort, int page) {
        TorrentSearchResult searchResult = new TorrentSearchResult();
        searchResult.setProviderName(name());
        searchResult.setKeyword(keyword);
        searchResult.setSort(sort);
        try {
            String respStr = requestSearch(keyword, TIMEOUT);
            handleResponse(respStr, searchResult);
        } catch (Exception e) {
            searchResult.setException(e);
        }
        return searchResult;
    }

    public String requestSearch(String keyword, int timeout) {
        String url = StrFormatter.format("{}/search/{}", getDomain(),
                URLEncoder.encode(keyword, StandardCharsets.UTF_8).replace("+", "%20"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeout))
                .header("referer", getDomain())
                .header("user-agent", USER_AGENT)
                .GET()
                .build();
        try {
            return HttpClientUtil.sendString(request).body();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("请求bt影视被中断", e);
        }
    }

    private void handleResponse(String response, TorrentSearchResult searchResult) {
        if (StringUtils.isBlank(response)) {
            return;
        }
        Document document = Jsoup.parse(response);
        Elements elementsByClass = document.getElementsByClass("module-items");
        if (CollectionUtils.isEmpty(elementsByClass)) {
            return;
        }
        Element moduleItemsBoxFirst = elementsByClass.getFirst();
        Elements moduleItems = moduleItemsBoxFirst.getElementsByClass("module-item");
        if (CollectionUtils.isEmpty(moduleItems)) {
            return;
        }
        for (Element moduleItem : moduleItems) {
            try {
                TorrentItem resultItem = new TorrentItem();

                Elements img = moduleItem.getElementsByTag("img");
                if (CollectionUtils.isNotEmpty(img)) {
                    resultItem.setCoverUrl(img.attr("data-src"));
                }

                String year = null;
                String category = null;
                String country = null;
                Elements moduleItemCaption = moduleItem.getElementsByClass("module-item-caption");
                if (CollectionUtils.isNotEmpty(moduleItemCaption)) {
                    Element element = moduleItemCaption.getFirst();
                    Elements span = element.getElementsByTag("span");
                    for (int i = 0; i < span.size(); i++) {
                        Element element1 = span.get(i);
                        if (i == 0) {
                            year = element1.text();
                        }
                        if (i == 1) {
                            category = element1.text();
                        }
                        if (i == 2) {
                            country = element1.text();
                        }
                    }
                }

                String title = null;
                String description = null;
                String detailHref = null;
                Elements moduleItemContent = moduleItem.getElementsByClass("module-item-content");
                if (CollectionUtils.isNotEmpty(moduleItemContent)) {
                    Element element = moduleItemContent.getFirst();
                    Elements item = element.getElementsByClass("module-item-style");
                    for (int i = 0; i < item.size(); i++) {
                        Element div = item.get(i);
                        if (i == 0) {
                            Elements a = div.getElementsByTag("a");
                            if (CollectionUtils.isNotEmpty(a)) {
                                Element first = a.first();
                                title = first.text();
                                detailHref = first.attr("href");
                            }
                        }
                        if (i == 1) {
                            description = div.text();
                        }
                    }
                }

                resultItem.setTitle(title);
                if (StringUtils.isNotBlank(detailHref)) {
                    resultItem.setDetailUrl(getDomain() + detailHref);
                }
                String meta = Stream.of(year, country, category)
                        .filter(StringUtils::isNotBlank)
                        .collect(Collectors.joining(" | "));
                if (StringUtils.isNotBlank(description)) {
                    resultItem.setDescription(StringUtils.isNotBlank(meta)
                            ? meta + "\n简介：" + description
                            : "简介：" + description);
                } else {
                    resultItem.setDescription(meta);
                }
                searchResult.getItems().add(resultItem);
            } catch (Exception e) {
                log.error("解析bt影视结果异常", e);
            }
        }
    }

    public String getDomain() {
        return StringUtils.removeEnd(Configs.getStr(ConfigKey.URL_CONF_BTBTLA_SEARCH, null), "/");
    }
}
