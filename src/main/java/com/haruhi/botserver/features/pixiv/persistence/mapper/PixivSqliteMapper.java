package com.haruhi.botserver.features.pixiv.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.haruhi.botserver.features.pixiv.persistence.entity.PixivSqlite;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface PixivSqliteMapper extends BaseMapper<PixivSqlite> {

    /**
     * 图库最大 id，供调用方在 Java 里算随机起点（0 表示空库/Max(id) 为 null）。
     */
    Long maxId();

    /**
     * 从 startId 起顺着 id 取 num 条。
     * <p>
     * 随机性全靠调用方给的 startId，SQL 里不出现 RAND()/RANDOM()，
     * 因此 SQLite 与 MySQL 都能跑（原实现用的 RAND() 是 MySQL 方言，SQLite 直接报
     * "no such function: RAND"，异常被分发器吞掉后裸命令会静默落到兜底聊天 handler）。
     *
     * @param num     取几条
     * @param isR18   是否只看指定分级，null 表示不区分
     * @param startId 随机起点，取自 {@code [0, maxId)}
     */
    List<PixivSqlite> roundByTagLimit(@Param("num")int num, @Param("isR18") Boolean isR18, @Param("startId") long startId);
    List<PixivSqlite> roundByTagAll(@Param("isR18") Boolean isR18, @Param("tag") String tag);
    List<PixivSqlite> roundByTagsAll(@Param("isR18") Boolean isR18, @Param("tags") List<String> tags);
}
