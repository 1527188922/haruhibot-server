package com.haruhi.botserver.infrastructure.web;

import com.haruhi.botserver.shared.error.BusinessException;
import com.haruhi.botserver.shared.model.HttpResp;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(Exception.class)
    public HttpResp handleAllUncaughtException(Exception e) {
        log.debug("全局异常：{}", e.getMessage());
        return HttpResp.fail(HttpResp.SERVER_ERROR, e.getMessage(), null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public HttpResp handleNoResourceFoundException(Exception e) {
        log.debug("未找到资源全局异常：{}", e.getMessage());
        return HttpResp.fail(HttpResp.NOT_FOUND, e.getMessage(), null);
    }

    /**
     * 上传体积超过 {@link MultipartLimits} 的限制。
     * <p>
     * 容器在解析 multipart 时就抛了，走不到接口里，只能在这里统一转成中文提示；
     * 没有这个 handler 会被上面的 Exception 兜住，前端只能看到一串英文的异常原文。
     * <p>
     * HTTP 状态仍然返回 200：本项目的约定是"业务失败都用 code 表达"，前端拦截器也只在
     * 状态码 200 时才把后端的 message 弹出来。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public HttpResp handleMaxUploadSizeExceeded(MaxUploadSizeExceededException e) {
        log.warn("上传体积超限：{}", e.getMessage());
        return HttpResp.fail(HttpResp.BUSI_ERROR, tooLargeMessage(), null);
    }

    /**
     * undertow 超限时抛的是 {@code FileTooLargeException}，被 Spring 包成 {@link MultipartException}，
     * 不会命中上面的 {@code MaxUploadSizeExceededException}；这里按原因链判断是不是体积问题。
     */
    @ExceptionHandler(MultipartException.class)
    public HttpResp handleMultipartException(MultipartException e) {
        if (isSizeExceeded(e)) {
            log.warn("上传体积超限：{}", e.getMessage());
            return HttpResp.fail(HttpResp.BUSI_ERROR, tooLargeMessage(), null);
        }
        log.error("解析上传请求异常", e);
        return HttpResp.fail(HttpResp.BUSI_ERROR, "上传请求解析失败：" + e.getMessage(), null);
    }

    @ExceptionHandler(BusinessException.class)
    public HttpResp handleBusinessException(BusinessException e) {
//        log.error("全局业务异常：{}", e.getMessage());
        return HttpResp.fail(e.getErrorCode(), e.getErrorMsg(), null);
    }

    private static String tooLargeMessage() {
        return "上传文件过大：单个文件不能超过 " + MultipartLimits.readable(MultipartLimits.MAX_FILE_BYTES)
                + "，单次请求不能超过 " + MultipartLimits.readable(MultipartLimits.MAX_REQUEST_BYTES);
    }

    /**
     * 沿原因链找 tomcat 的 FileSizeLimitExceeded / undertow 的 FileTooLarge，或者文案里带 "size/large"
     */
    private static boolean isSizeExceeded(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String name = cause.getClass().getSimpleName();
            if (name.contains("FileTooLarge") || name.contains("SizeLimitExceeded")
                    || name.contains("SizeExceeded")) {
                return true;
            }
            String message = cause.getMessage();
            if (message != null && (message.contains("too large") || message.contains("exceeds")
                    || message.contains("size"))) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }
}
