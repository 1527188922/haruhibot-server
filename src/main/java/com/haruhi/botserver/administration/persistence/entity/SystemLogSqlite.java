package com.haruhi.botserver.administration.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.haruhi.botserver.infrastructure.persistence.DataBaseConst;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import lombok.Data;

import java.util.Date;

@Data
@TableName(value = DataBaseConst.T_SYSTEM_LOG)
public class SystemLogSqlite {
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;
    private String traceId;
    private String businessModule;
    /**
     * 上报事件关联的群号，私聊/非事件线程为 null
     */
    private Long groupId;
    /**
     * 上报事件关联的用户QQ，非事件线程为 null
     */
    private Long userId;
    /**
     * 上报事件原始payload，非事件线程为 null
     */
    private String rawMsg;
    private String level;
    private String loggerName;
    private String className;
    private String methodName;
    private String threadName;
    private String message;
    private String throwable;
    private String requestMethod;
    private String requestUri;
    private String queryString;
    private String clientIp;
    private String userName;
    private String handlerClass;
    private String handlerMethod;
    private String createTime;

    /**
     * 列表展示用头像地址，不入库
     */
    @TableField(exist = false)
    private String groupAvatarUrl;
    @TableField(exist = false)
    private String userAvatarUrl;

    public Date createTimeParsed() {
        return DateTimeUtil.parseDate(createTime, DateTimeUtil.PatternEnum.yyyyMMddHHmmssSSS);
    }
}
