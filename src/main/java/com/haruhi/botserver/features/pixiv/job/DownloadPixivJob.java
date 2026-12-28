package com.haruhi.botserver.features.pixiv.job;

import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.pixiv.persistence.entity.PixivSqlite;
import com.haruhi.botserver.infrastructure.scheduling.AbstractJob;
import com.haruhi.botserver.shared.context.EventContext;
import com.haruhi.botserver.shared.util.HttpClientUtil;
import com.haruhi.botserver.features.pixiv.service.PixivSqliteService;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

@Slf4j
@Component
public class DownloadPixivJob extends AbstractJob {

    @Override
    public String cronExpression() {
        return Configs.getStr(ConfigKey.JOB_DOWNLOAD_PIXIV_CRON);
    }

    @Autowired
    private PixivSqliteService pixivService;

    @Override
    public void execute(JobExecutionContext jobExecutionContext) throws JobExecutionException {
        Map<String,Object> param = new HashMap<>(2);
        param.put("num",20);
        param.put("r18",0);

        Map<String,Object> paramR18 = new HashMap<>(2);
        paramR18.put("num",20);
        paramR18.put("r18",1);

        int taskSize = 2;
        int r18TaskSize = 1;
        try (ExecutorService executor = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor())){
            List<DownloadTask> downloadTasks = new ArrayList<>();
            for (int i = 0; i < taskSize; i++) {
                DownloadTask downloadTask = new DownloadTask(param);
                downloadTasks.add(downloadTask);
            }
            for (int i = 0; i < r18TaskSize; i++) {
                DownloadTask downloadTask = new DownloadTask(paramR18);
                downloadTasks.add(downloadTask);
            }

            List<CompletableFuture<LoliconPixResp>> futures = downloadTasks.stream()
                    .map(callable -> CompletableFuture.supplyAsync(() -> {
                        try {
                            return callable.call();
                        } catch (Exception e) {
                            log.error("下载pixiv异常",e);
                            return null;
                        }
                    }, executor)).toList();

            CompletableFuture<List<LoliconPixResp>> allResults = CompletableFuture.allOf(
                    futures.toArray(new CompletableFuture[0])
            ).thenApply(v -> futures.stream()
                    .map(CompletableFuture::join)
                    .collect(Collectors.toList())
            );
            List<LoliconPixResp> results = allResults.join();
            if (CollectionUtils.isEmpty(results)) {
               return;
            }
            List<LoliconPixResp> respList = results.stream().filter(Objects::nonNull).toList();
            respList.forEach(resp -> {
                List<LoliconPixResp.PixivItem> data = resp.getData();
                if(CollectionUtils.isEmpty(data)){
                    log.error("response.getData() = null");
                    return;
                }
                int total = 0;
                for (LoliconPixResp.PixivItem pixivItem : data) {
                    long count = pixivService.count(new LambdaQueryWrapper<PixivSqlite>()
                            .eq(PixivSqlite::getImgUrl,pixivItem.getUrls().getOriginal()));
                    if(count == 0){
                        PixivSqlite pixivSqlite = new PixivSqlite();
                        pixivSqlite.setPid(pixivItem.getPid());
                        pixivSqlite.setTitle(pixivItem.getTitle());
                        pixivSqlite.setWidth(pixivItem.getWidth());
                        pixivSqlite.setHeight(pixivItem.getHeight());
                        pixivSqlite.setImgUrl(pixivItem.getUrls().getOriginal());
                        pixivSqlite.setUid(pixivItem.getUid());
                        pixivSqlite.setAuthor(pixivItem.getAuthor());
                        pixivSqlite.setIsR18(pixivItem.getR18() ? 1 : 0);
                        pixivSqlite.setTags(StringUtils.join(pixivItem.getTags(),","));
                        if(pixivService.save(pixivSqlite)){
                            total++;
                        }
                    }
                }
                log.info("本次pixiv下载{}条",total);
            });
        }
    }

    @AllArgsConstructor
    private static class DownloadTask implements Callable<LoliconPixResp>{
        private final Map<String,Object> param;

        @Override
        public LoliconPixResp call() throws Exception {
            String s = HttpClientUtil.buildUrlWithQuery(Configs.getStr(ConfigKey.URL_CONF_LOLICON), param);
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(s))
                    .timeout(Duration.ofMillis(12 * 1000))
                    .header("User-Agent", HttpClientUtil.USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<String> response = HttpClientUtil.sendString(httpRequest);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.error("response.getStatus() = {}", response.statusCode());
                return null;
            }
            String body = response.body();
            if(StringUtils.isBlank(body)){
                log.error("response = null");
                return null;
            }
            return JSONObject.parseObject(body, LoliconPixResp.class);
        }
    }

    @Data
    public static class LoliconPixResp implements Serializable {
        private String error;
        private List<PixivItem> data;
        @Data
        public static class PixivItem implements Serializable {
            private String pid;
            private String p;
            private String uid;
            private String title;
            private String author;
            private Boolean r18;
            private Integer width;
            private Integer height;
            private List<String> tags;
            private String ext;
            private Long uploadDate;
            private Url urls;
            @Data
            public static class Url implements Serializable {
                private String original;
            }
        }
    }
}
