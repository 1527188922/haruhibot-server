package com.haruhi.botserver.features.reply.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haruhi.botserver.features.reply.model.CustomReplyGroup;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupAttr;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupQuery;
import com.haruhi.botserver.features.reply.model.CustomReplyStats;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface CustomReplySqliteMapper extends BaseMapper<CustomReplySqlite> {

    /*
     * 分组（正则视图）查询走 XML：GROUP BY + HAVING + 组级 EXISTS 用 Wrapper 表达不出来，
     * 而且分组分页的 total 是"组数"，不能交给分页插件自动 count。
     */

    /**
     * 分页查询正则分组（一条一个 regex）
     */
    List<CustomReplyGroup> searchGroups(@Param("q") CustomReplyGroupQuery query);

    /**
     * 满足条件的正则分组总数
     */
    Long countGroups(@Param("q") CustomReplyGroupQuery query);

    /**
     * 指定这批 regex 的属性取值分布，用于拼"类型 / 范围 / @模式 / 群号"以及混合标记
     */
    List<CustomReplyGroupAttr> listGroupAttrs(@Param("regexList") List<String> regexList);

    /**
     * 总量统计（正则数 / 回复数 / 启用数）
     */
    CustomReplyStats selectTotals();

    /**
     * 组状态分布与混合组数
     */
    CustomReplyStats selectGroupStats();
}
