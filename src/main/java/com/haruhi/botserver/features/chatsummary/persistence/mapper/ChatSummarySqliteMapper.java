package com.haruhi.botserver.features.chatsummary.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haruhi.botserver.features.chatsummary.persistence.entity.ChatSummarySqlite;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ChatSummarySqliteMapper extends BaseMapper<ChatSummarySqlite> {
}
