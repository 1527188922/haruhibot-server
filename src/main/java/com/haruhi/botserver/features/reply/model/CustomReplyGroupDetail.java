package com.haruhi.botserver.features.reply.model;

import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 某个正则下的全部回复（右侧明细面板）
 */
@Data
public class CustomReplyGroupDetail {

    private String regex;
    /**
     * 该组真实条数（含禁用）
     */
    private long total;
    /**
     * 是否因为超过上限只返回了一部分
     */
    private boolean truncated;
    private List<CustomReplySqlite> records = new ArrayList<>();
}
