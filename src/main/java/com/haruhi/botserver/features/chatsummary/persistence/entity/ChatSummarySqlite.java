package com.haruhi.botserver.features.chatsummary.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.haruhi.botserver.infrastructure.persistence.DataBaseConst;
import lombok.Data;

/**
 * 群聊昨日总结缓存：同一个 bot、同一个群、同一天只有一条成功记录。
 */
@Data
@TableName(DataBaseConst.T_CHAT_SUMMARY)
public class ChatSummarySqlite {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private Long selfId;
    private Long groupId;
    private String summaryDate;
    private String title;
    private String verdict;
    private String contentJson;
    private Integer messageCount;
    private Integer activeUsers;
    private String model;
    private Integer promptTokens;
    private Integer completionTokens;
    private String imageFile;
    private String createdAt;
    private String updatedAt;
}
