package com.haruhi.botserver.administration.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.haruhi.botserver.administration.persistence.entity.BotOnlineRecordSqlite;
import com.haruhi.botserver.administration.model.BotOnlineRecordQueryReq;
import com.haruhi.botserver.administration.model.BotOnlineRecordResp;
import com.haruhi.botserver.integration.onebot.model.SubTypeEnum;

import java.util.List;

public interface BotOnlineRecordService extends IService<BotOnlineRecordSqlite> {

    /**
     * 查询指定机器人最近n条上下线记录，按事件时间倒序
     * 不限制时间范围：机器人可能长时间在线且无新事件，限制时间会查不到最近一条
     */
    List<BotOnlineRecordSqlite> listLatest(Long selfId, int limit);

    /**
     * 分页查询上下线记录，未指定时间范围时默认近一周
     */
    IPage<BotOnlineRecordResp> search(BotOnlineRecordQueryReq request);

    /**
     * 是否为在线事件（连接建立/QQ登录）
     */
    static boolean isOnline(String subType) {
        return SubTypeEnum.connect.name().equals(subType) || SubTypeEnum.enable.name().equals(subType);
    }

    /**
     * 事件子类型的中文描述
     */
    static String eventText(String subType) {
        if (SubTypeEnum.connect.name().equals(subType)) {
            return "连接建立";
        }
        if (SubTypeEnum.enable.name().equals(subType)) {
            return "QQ 登录";
        }
        if (SubTypeEnum.disable.name().equals(subType)) {
            return "QQ 退出";
        }
        return subType;
    }
}
