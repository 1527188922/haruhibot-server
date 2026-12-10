package com.haruhi.botserver.infrastructure.web;

import java.nio.file.Path;

/**
 * 上传体积限制的<b>唯一声明处</b>
 * <p>
 * 由 {@link com.haruhi.botserver.bootstrap.UndertowMultipartConfig} 应用到 Undertow 的
 * {@code DeploymentInfo}，不写在配置文件里：本项目用的是 undertow，{@code server.tomcat.*} 那些键无效，
 * 而 multipart 阈值只影响容器解析，属于纯部署参数。
 * <p>
 * 限制是「每个 servlet 一份」的，Spring 与 Undertow 都不支持按接口单独设置，
 * 所以这里只能给出一组全局值，接口内部再按业务需要做更细的校验。
 */
public final class MultipartLimits {

    /**
     * 单个文件上限：手机原图 3~8MB，视频再大 onebot 侧发送也基本会失败
     */
    public static final long MAX_FILE_BYTES = 50L * 1024 * 1024;

    /**
     * 单次请求上限，要比单文件大一些：请求里还有正则等其他表单字段和 multipart 边界
     */
    public static final long MAX_REQUEST_BYTES = 60L * 1024 * 1024;

    /**
     * 超过这个体积就不在内存里缓存，直接落临时文件
     */
    public static final int FILE_SIZE_THRESHOLD = 512 * 1024;

    /**
     * multipart 临时文件目录，留空表示用系统临时目录
     */
    public static final String LOCATION = "";

    private MultipartLimits() {
    }

    /**
     * 字节数转成前端能直接展示的文本：不足 1MB 用 KB，否则用 MB
     */
    public static String readable(long bytes) {
        if (bytes < 0) {
            return "不限";
        }
        if (bytes < 1024) {
            return bytes + "B";
        }
        if (bytes < 1024 * 1024) {
            return Math.max(1, Math.round(bytes / 1024.0)) + "KB";
        }
        return Math.round(bytes / 1024.0 / 1024.0) + "MB";
    }

    /**
     * 临时文件目录（{@link #LOCATION} 为空时用系统临时目录）
     */
    public static String location() {
        return LOCATION.isBlank() ? Path.of(System.getProperty("java.io.tmpdir")).toString() : LOCATION;
    }
}
