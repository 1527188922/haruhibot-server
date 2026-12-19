package com.haruhi.botserver.features.bilibili.client.model.bilibili;

import lombok.Data;
import org.apache.commons.collections4.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Data
public class PlayUrlInfo {


    private String from;
    private String result;

    private String message;
    private Integer quality;
    private List<Integer> acceptQuality;
    private String format;
    private Long timelength;
    private String acceptFormat;

    private List<String> acceptDescription;
    private Integer videoCodecid;
    private String seekParam;
    private String seekType;
    private List<Durl> durl;

    private List<SupportFormat> supportFormats;

    private String highFormat;

    public String getDurlFirst(){
        if (CollectionUtils.isNotEmpty(durl)) {
            return durl.getFirst().getUrl();
        }
        return null;
    }

    /**
     * 下载地址候选列表：主地址 + backup_url，去重并排序。
     * <p>
     * 普通CDN优先，mcdn(PCDN)放最后：PCDN节点可能中途断开连接，只返回不完整数据。
     */
    public List<String> getDownloadUrls() {
        if (CollectionUtils.isEmpty(durl)) {
            return Collections.emptyList();
        }
        Durl first = durl.getFirst();
        Set<String> urlSet = new LinkedHashSet<>();
        addIfNotBlank(urlSet, first.getUrl());
        if (CollectionUtils.isNotEmpty(first.getBackupUrl())) {
            first.getBackupUrl().forEach(url -> addIfNotBlank(urlSet, url));
        }
        List<String> urls = new ArrayList<>(urlSet);
        urls.sort(Comparator.comparingInt(PlayUrlInfo::urlPriority));
        return urls;
    }

    /**
     * 第一个分片（durl[0]）的完整文件大小，单位字节，用于下载完成后校验文件是否完整
     */
    public Long getDurlFirstSize() {
        if (CollectionUtils.isEmpty(durl)) {
            return null;
        }
        return durl.getFirst().getSize();
    }

    private static void addIfNotBlank(Set<String> urls, String url) {
        if (url != null && !url.isBlank()) {
            urls.add(url);
        }
    }

    private static int urlPriority(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("mcdn") || lower.contains("mountaintoys") ? 1 : 0;
    }


    @Data
    public static class Durl {
        private Integer order;
        private Long length;
        private Long size;
        private String ahead;
        private String vhead;
        private String url;
        private List<String> backupUrl;
    }

    @Data
    public static class SupportFormat {
        private Integer quality;
        private String format;
        private String newDescription;
        private String displayDesc;
        private String superscript;

    }




}
