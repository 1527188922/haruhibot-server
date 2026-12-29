package com.haruhi.botserver.features.imagesearch.client.engine;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.haruhi.botserver.features.imagesearch.client.EngineType;
import com.haruhi.botserver.features.imagesearch.client.HttpData;
import com.haruhi.botserver.features.imagesearch.client.PicImageSearchUtil;
import com.haruhi.botserver.features.imagesearch.client.SearchInput;
import com.haruhi.botserver.features.imagesearch.client.SearchItem;
import com.haruhi.botserver.features.imagesearch.client.SearchResponse;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.IdUtil;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.Map;

/**
 * avscan 识图引擎
 * <p>
 * 通过 multipart/form-data 上传图片到 /search，返回匹配的番号及相似帧列表
 */
@Component
public class Avscan extends AbstractSearchEngine<Avscan> {

    public Avscan() {
        super("https://www.avscan.cc", 60_000);
        headers.put("Accept", "*/*");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8,en-GB;q=0.7,en-US;q=0.6");
        headers.put("Origin", baseUrl);
        headers.put("Referer", baseUrl + "/");
    }

    @Override
    public EngineType type() {
        return EngineType.AVSCAN;
    }

    @Override
    protected SearchResponse doSearch(SearchInput input) {
        File tempFile = null;
        File uploadFile;
        if (input.hasFile()) {
            uploadFile = input.file().orElseThrow();
        } else if (input.hasUrl()) {
            tempFile = new File(FileUtil.getAppTempDir() + File.separator + IdUtil.uuid() + ".jpg");
            uploadFile = downloadFile(input.url().orElseThrow(), tempFile);
        } else {
            throw new IllegalArgumentException("Either url or file must be provided");
        }
        try {
            HttpData http = postForm("search", null, null, Map.of("file", uploadFile));
            JSONObject json = PicImageSearchUtil.parseJson(http.body());
            return parseAvscan(json, http.url(), http.statusCode());
        } finally {
            if (tempFile != null) {
                tempFile.delete();
            }
        }
    }

    private SearchResponse parseAvscan(JSONObject json, String url, int statusCode) {
        SearchResponse response = new SearchResponse(EngineType.AVSCAN, url, json, statusCode);
        JSONArray results = json.getJSONArray("results");
        if (results == null) {
            return response;
        }
        for (Object obj : results) {
            JSONObject result = (JSONObject) obj;
            JSONArray frames = result.getJSONArray("frames");
            response.add(new SearchItem()
                    .origin(result)
                    .title(result.getString("video_code"))
                    .similarity(result.getDoubleValue("best_similarity"))
                    .thumbnail(bestFrameThumb(frames))
                    .put("video_code", result.get("video_code"))
                    .put("best_similarity", result.get("best_similarity"))
                    .put("frames", frames));
        }
        return response;
    }

    private String bestFrameThumb(JSONArray frames) {
        if (frames == null || frames.isEmpty()) {
            return "";
        }
        JSONObject best = frames.getJSONObject(0);
        double bestSimilarity = best.getDoubleValue("similarity");
        for (int i = 1; i < frames.size(); i++) {
            JSONObject frame = frames.getJSONObject(i);
            double similarity = frame.getDoubleValue("similarity");
            if (similarity > bestSimilarity) {
                best = frame;
                bestSimilarity = similarity;
            }
        }
        return absoluteThumb(best.getString("thumb"));
    }

    private String absoluteThumb(String thumb) {
        if (StringUtils.isBlank(thumb)) {
            return "";
        }
        if (thumb.startsWith("http://") || thumb.startsWith("https://")) {
            return thumb;
        }
        if (thumb.startsWith("//")) {
            return "https:" + thumb;
        }
        return baseUrl + (thumb.startsWith("/") ? thumb : "/" + thumb);
    }
}
