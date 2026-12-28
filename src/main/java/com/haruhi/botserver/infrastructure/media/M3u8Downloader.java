package com.haruhi.botserver.infrastructure.media;

import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.context.EventContext;

import cn.hutool.core.util.CharsetUtil;
import io.lindstrom.m3u8.model.MediaPlaylist;
import io.lindstrom.m3u8.model.MediaSegment;
import io.lindstrom.m3u8.parser.MediaPlaylistParser;
import io.lindstrom.m3u8.parser.PlaylistParserException;
import lombok.Data;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.MutablePair;

import java.io.*;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Slf4j
public class M3u8Downloader {

    public static final String INDEX_FILE_NAME = "index.m3u8";
    public static final String MERGED_FILE_NAME = "merged.mp4";

    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36";
    private static final Duration TS_REQUEST_TIMEOUT = Duration.ofSeconds(60);

    /**
     * HttpClient 线程安全，静态复用一份，避免每次请求都新建连接池
     */
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public static String getM3u8IndexContent(String m3u8Url, int timeout) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(m3u8Url))
                    .timeout(Duration.ofMillis(timeout))
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<String> response = HTTP_CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.error("获取m3u8索引响应异常 status:{} url:{}", response.statusCode(), m3u8Url);
                return null;
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("获取m3u8索引被中断 {}", m3u8Url, e);
            return null;
        } catch (Exception e) {
            log.error("获取m3u8索引异常 {}", m3u8Url, e);
            return null;
        }
    }

    public static MediaPlaylist readPlaylist(String m3u8Content) throws PlaylistParserException {
        return new MediaPlaylistParser().readPlaylist(m3u8Content);
    }

    public static void mergeTsFiles(List<File> tsFiles, File outputFile, boolean delts, Comparator<File> sorter) {
        File parentFile = outputFile.getParentFile();
        if (sorter != null) {
            tsFiles.sort(sorter);
        }
        FileUtil.mkdirs(parentFile.getAbsolutePath());
        if (outputFile.exists()) {
            outputFile.delete();
        }
        boolean ex = false;
        try (FileOutputStream outputStream = new FileOutputStream(outputFile)) {
            for (File tsFile : tsFiles) {
                try (FileInputStream inputStream = new FileInputStream(tsFile)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = inputStream.read(buffer)) != -1) {
                        outputStream.write(buffer, 0, bytesRead);
                    }
                }
            }
        } catch (IOException e) {
            log.error("合并文件异常 {}",outputFile,e);
            ex = true;
        }
        if (ex) {
            if (!outputFile.delete()) {
                log.error("删除异常合并文件失败");
            }
            return;
        }
        if (delts) {
            tsFiles.forEach(File::delete);
        }
    }

    /**
     * 下载索引文件到本地目录
     * 索引文件如果存在且内容非空，则跳过下载直接返回索引txt内容
     * @param m3u8IndexUrl 索引文件url
     * @param outputTsFilesPath 下载目录
     * @return 索引文件txt内容
     */
    public static String downloadIndexFile(String m3u8IndexUrl, File outputTsFilesPath) {
        String m3u8IndexContent = null;
        String absolutePath = outputTsFilesPath.getAbsolutePath();
        String m3u8FileStr = absolutePath + File.separator + INDEX_FILE_NAME;
        File m3u8IndexFile = new File(m3u8FileStr);
        if (outputTsFilesPath.exists() && outputTsFilesPath.isDirectory()) {
            if (m3u8IndexFile.isFile()) {
                m3u8IndexContent = cn.hutool.core.io.FileUtil.readString(m3u8IndexFile, CharsetUtil.CHARSET_UTF_8);
            }
        }
        if (StringUtils.isBlank(m3u8IndexContent)) {
            // 本地未获取到 请求url
            m3u8IndexContent = getM3u8IndexContent(m3u8IndexUrl, 10 * 1000);
            if (StringUtils.isBlank(m3u8IndexContent)) {
                return null;
            }
            FileUtil.mkdirs(absolutePath);
            cn.hutool.core.io.FileUtil.writeString(m3u8IndexContent, m3u8IndexFile, CharsetUtil.CHARSET_UTF_8);
        }
        return m3u8IndexContent;
    }


    /**
     * 索引文件：outputTsFilesPath + \\ + index.m3u8
     * 合并文件：outputTsFilesPath + \\ + merged.mp4
     * UrlProcessor未设置时，默认将相对路径按索引文件url拼接为完整地址
     * @param options 下载配置
     */
    public static void downloadTsAndMerge(DownloadOptions options) {
        String m3u8IndexUrl = options.getM3u8IndexUrl();
        File outputTsFilesPath = options.getOutputTsFilesPath();
        String m3u8IndexContent = downloadIndexFile(m3u8IndexUrl, outputTsFilesPath);
        if (StringUtils.isBlank(m3u8IndexContent)) {
            log.error("索引文件获取失败 {}", m3u8IndexUrl);
            return;
        }
        MediaPlaylist mediaPlaylist = null;
        try {
            mediaPlaylist = readPlaylist(m3u8IndexContent);
        } catch (PlaylistParserException e) {
            log.error("解析索引内容异常 {}", m3u8IndexContent, e);
            return;
        }

        UrlProcessor urlProcessor = options.getUrlProcessor() != null
                ? options.getUrlProcessor()
                : (input, e) -> URI.create(m3u8IndexUrl).resolve(input.trim()).toString();
        List<MediaSegment> mediaSegments = mediaPlaylist.mediaSegments();
        String absolutePath = outputTsFilesPath.getAbsolutePath();
        // <ts分片完整url, 文件本地保存路径>
        List<MutablePair<String, File>> needDownload = mediaSegments.stream().map(e -> {
            String uri = e.uri();
            if (!isAbsoluteUrl(uri)) {
                uri = urlProcessor.process(uri, new MalformedURLException("ts分片url不是完整地址: " + uri));
                log.info("处理后的url:{} 原url:{}", uri, e.uri());
            }
            // 从ts分片url提取文件名，取url最后一截作为文件名
            String partFileName = getPartFileName(uri);
            File tsfile = new File(absolutePath + File.separator + partFileName);
            return MutablePair.of(uri, tsfile);
        }).filter(e -> {
            File tsfile = e.getRight();
            // 找出不存在本地ts分片文件的进行下载
            return !tsfile.exists() || !tsfile.isFile() || tsfile.length() <= 0;
        }).collect(Collectors.toList());
        List<MutablePair<String, File>> failedMutablePairs = null;
        if (CollectionUtils.isNotEmpty(needDownload)) {
            int last = -1;
            do{
                failedMutablePairs = downloadTs(needDownload);
                if (last == failedMutablePairs.size()) {
                    log.error("上次失败ts数量和本次相同，结束下载 {}",last);
                    break;
                }
                last = failedMutablePairs.size();
            } while (CollectionUtils.isNotEmpty(failedMutablePairs));
        }

        if (CollectionUtils.isNotEmpty(failedMutablePairs)) {
            log.error("存在失败ts 本次不合并视频 {}",failedMutablePairs.size());
            return;
        }

        File[] files = outputTsFilesPath.listFiles((dir, name) -> name.endsWith(".ts") || name.endsWith(".TS"));
        if (files == null) {
            log.error("不存在ts后缀的文件 {}",outputTsFilesPath);
            return;
        }
        mergeTsFiles(Arrays.asList(files), new File(absolutePath + File.separator + MERGED_FILE_NAME), options.isDelts(), options.getSorter());
    }

    private static List<MutablePair<String, File>> downloadTs(List<MutablePair<String, File>> needDownload) {
        List<MutablePair<String, File>> failed = new ArrayList<>();
        try (ExecutorService executorService = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor())){
            CountDownLatch countDownLatch = new CountDownLatch(needDownload.size());
            for (MutablePair<String, File> mutablePair : needDownload) {
                executorService.execute(() -> {
                    String uri = mutablePair.getLeft();
                    HttpRequest request = HttpRequest.newBuilder(URI.create(uri))
                            .timeout(TS_REQUEST_TIMEOUT)
                            .header("User-Agent", USER_AGENT)
                            .GET()
                            .build();
                    try {
                        HttpResponse<InputStream> response = HTTP_CLIENT.send(request,
                                HttpResponse.BodyHandlers.ofInputStream());
                        try (InputStream in = response.body()) {
                            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                                log.error("下载ts响应异常 status:{} uri:{}", response.statusCode(), uri);
                                return;
                            }
                            File file = mutablePair.getRight();
                            file.delete();
                            Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        }
                    } catch (Exception e) {
                        failed.add(mutablePair);
                        log.error("下载ts异常 {}", uri, e);
                    } finally {
                        countDownLatch.countDown();
                    }
                });
            }
            countDownLatch.await();
        } catch (InterruptedException e) {
            log.error("下载ts时线程中断异常",e);
        }
        return failed;
    }

    /**
     * 判断是否为带scheme的完整url，相对路径（如 sample-000.ts、/path/x.ts）返回false
     */
    private static boolean isAbsoluteUrl(String url) {
        try {
            return URI.create(url).isAbsolute();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String getPartFileName(String url) {
        String[] split = url.split("/");
        String last = split[split.length - 1];
        String[] split1 = last.split("\\?");
        return split1[0];
    }

    public static void main(String[] args) {
        try {
            downloadTsAndMerge(new DownloadOptions()
                    .setM3u8IndexUrl("https://cdn.ai2done.com/sample-file/video/sample-1MB.m3u8")
                    .setOutputTsFilesPath(new File("D:\\temp\\test\\tstest"))
                    .setDelts(false));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Data
    @Accessors(chain = true)
    public static class DownloadOptions {
        /** 索引文件url */
        private String m3u8IndexUrl;
        /** ts分片输出目录，同时存放 index.m3u8 与 merged.mp4 */
        private File outputTsFilesPath;
        /** 非完整url的分片处理器，未设置时默认按索引文件url拼接 */
        private UrlProcessor urlProcessor;
        /** ts文件排序器，合并前排序 */
        private Comparator<File> sorter;
        /** 合并完成后是否删除ts文件 */
        private boolean delts = true;
    }

    @FunctionalInterface
    public interface UrlProcessor {
        String process(String input, MalformedURLException e);
    }
}
