package com.haruhi.botserver.features.reply.model;

import lombok.Data;

/**
 * 自定义回复新增/修改的表单参数
 * <p>
 * 与 {@code CustomReplySqlite} 的区别：不含 {@code deleted} / {@code groupCount} ——
 * 状态（启用/禁用）由列表上的开关单独走 {@code /customReply/updateStatus} 切换，
 * {@code groupCount} 是查询时算出来的；文件通过 multipart 的 {@code file} 单独传，不放在这里。
 */
@Data
public class CustomReplySaveReq {

    /**
     * 修改时必填；新增时忽略
     */
    private Long id;
    private String regex;
    private String reply;
    /**
     * 取值见 {@link CustomReplyTypeEnum}，为空按 text 处理
     */
    private String cqType;
    /**
     * 已有文件（修改时"不动文件"或"手动指定路径"用）；上传了新文件时以新文件为准
     */
    private String relativePath;
    /**
     * 外链地址，上传了文件或填了 relativePath 时失效
     */
    private String url;
    private String groupIds;
    private String messageType;
    private String atBotMode;
}
