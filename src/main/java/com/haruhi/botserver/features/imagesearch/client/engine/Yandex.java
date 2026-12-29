package com.haruhi.botserver.features.imagesearch.client.engine;

import com.haruhi.botserver.features.imagesearch.client.EngineType;
import com.haruhi.botserver.features.imagesearch.client.HttpData;
import com.haruhi.botserver.features.imagesearch.client.PicImageSearchUtil;
import com.haruhi.botserver.features.imagesearch.client.SearchInput;
import com.haruhi.botserver.features.imagesearch.client.SearchItem;
import com.haruhi.botserver.features.imagesearch.client.SearchResponse;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 实测：国内网络直连会被 Yandex 拦截（返回 service is under construction 页面），需要科学上网
 */
@Component
public class Yandex extends AbstractSearchEngine<Yandex> {
        public Yandex() {
            super("https://yandex.com/images/search");
        }

        @Override
        public EngineType type() {
            return EngineType.YANDEX;
        }

        @Override
        protected SearchResponse doSearch(SearchInput input) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("rpt", "imageview");
            params.put("cbir_page", "sites");
            HttpData http;
            if (input.hasUrl()) {
                params.put("url", input.url().orElseThrow());
                http = get("", params);
            } else if (input.hasFile()) {
                http = postForm("", params, Map.of("prg", 1), Map.of("upfile", input.file().orElseThrow()));
            } else {
                throw new IllegalArgumentException("Either url or file must be provided");
            }
            return parseYandex(http.body(), http.url(), http.statusCode());
        }

        private SearchResponse parseYandex(String html, String url, int statusCode) {
            Document document = Jsoup.parse(html, url);
            SearchResponse response = new SearchResponse(EngineType.YANDEX, url, html, statusCode);
            for (Element item : document.select(".CbirSites-Item, .serp-item, .CbirSimilar-Item")) {
                Element link = item.selectFirst("a[href]");
                Element img = item.selectFirst("img");
                response.add(new SearchItem()
                        .origin(item.outerHtml())
                        .title(item.text())
                        .url(link == null ? "" : link.absUrl("href"))
                        .thumbnail(img == null ? "" : PicImageSearchUtil.firstNonBlank(img.absUrl("src"), img.attr("src"))));
            }
            return response;
        }
    }
