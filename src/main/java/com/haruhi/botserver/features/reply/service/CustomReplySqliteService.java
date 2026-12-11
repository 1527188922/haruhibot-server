package com.haruhi.botserver.features.reply.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.haruhi.botserver.features.reply.model.CustomReplyBatchUpdateReq;
import com.haruhi.botserver.features.reply.model.CustomReplyGroup;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupDetail;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupQueryReq;
import com.haruhi.botserver.features.reply.model.CustomReplyQueryReq;
import com.haruhi.botserver.features.reply.model.CustomReplyStats;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;

import java.util.List;

public interface CustomReplySqliteService extends IService<CustomReplySqlite> {


    void loadToCache();

    void clearCache();

    /**
     * 管理端分页查询（按回复行）
     */
    IPage<CustomReplySqlite> search(CustomReplyQueryReq request);

    /**
     * 管理端分页查询（按正则分组，一条一个 regex）。
     * 返回的 {@code total} 是<b>正则数</b>，不是回复条数
     */
    IPage<CustomReplyGroup> searchGroups(CustomReplyGroupQueryReq request);

    /**
     * 某个正则下的全部回复（含禁用），按 id 升序
     */
    CustomReplyGroupDetail groupDetail(String regex);

    /**
     * 顶部统计口径：正则数 / 回复数 / 启用数 / 混合组数
     */
    CustomReplyStats stats();

    /**
     * 整组批量修改：只改触发范围、@机器人、状态、指定群四项
     *
     * @return 实际影响的行数
     */
    int batchUpdate(CustomReplyBatchUpdateReq request);

    /**
     * 删除整组（该 regex 下的所有回复）
     *
     * @return 实际删除的行数
     */
    int deleteGroups(List<String> regexList);

    /**
     * 所有记录引用到的本地文件（相对路径），给孤儿文件清理用
     */
    List<String> listAllRelativePaths();
}
