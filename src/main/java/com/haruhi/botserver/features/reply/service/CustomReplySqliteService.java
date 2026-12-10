package com.haruhi.botserver.features.reply.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.haruhi.botserver.features.reply.model.CustomReplyQueryReq;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;

import java.util.List;

public interface CustomReplySqliteService extends IService<CustomReplySqlite> {


    void loadToCache();

    void clearCache();

    /**
     * 管理端分页查询
     */
    IPage<CustomReplySqlite> search(CustomReplyQueryReq request);

    /**
     * 所有记录引用到的本地文件（相对路径），给孤儿文件清理用
     */
    List<String> listAllRelativePaths();
}
