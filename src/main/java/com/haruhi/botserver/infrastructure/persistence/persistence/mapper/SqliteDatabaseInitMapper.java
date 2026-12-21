package com.haruhi.botserver.infrastructure.persistence.persistence.mapper;

import com.haruhi.botserver.infrastructure.persistence.persistence.entity.IndexInfoSqlite;
import com.haruhi.botserver.infrastructure.persistence.persistence.entity.TableInfoSqlite;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface SqliteDatabaseInitMapper {

    List<TableInfoSqlite> pragmaTableInfo(@Param("tableName") String tableName);

    List<IndexInfoSqlite> pragmaIndexList(@Param("tableName") String tableName);


    int createIndex(@Param("tableName") String tableName, @Param("column") String column);

    int createIndexEnhance(@Param("tableName") String tableName,
                           @Param("indexName") String indexName,
                           @Param("columns") String columns,
                           @Param("unique") Boolean unique);

    int addColumn(@Param("tableName") String tableName, @Param("column") String column,@Param("type") String type,@Param("notNull") boolean notNull,@Param("default") String defaultValue);

    /**
     * 群聊天记录表
     * @param tableName
     * @return
     */
    int createChatRecord(@Param("tableName") String tableName);

    int createChatRecordGroup(@Param("tableName") String tableName);
    int createChatRecordPrivate(@Param("tableName") String tableName);



    int createChatRecordExtend(@Param("tableName") String tableName);

    int createChatRecordExtendV2(@Param("tableName") String tableName);

    /**
     * 戳一戳回复表
     * @param tableName
     * @return
     */
    int createPokeReply(@Param("tableName") String tableName);

    /**
     * 自定义回复表
     * @param tableName
     * @return
     */
    int createCustomReply(@Param("tableName") String tableName);

    /**
     * 词条表
     * @param tableName
     * @return
     */
    int createWordStrip(@Param("tableName") String tableName);
    /**
     * pixiv图库表
     * @param tableName
     * @return
     */
    int createPixiv(@Param("tableName") String tableName);

    int createJmAlbum(@Param("tableName") String tableName);

    int createJmChapterImage(@Param("tableName") String tableName);

    /**
     * JM收藏夹（文件夹）
     */
    int createJmFavorite(@Param("tableName") String tableName);

    /**
     * JM收藏夹-漫画关联表，同一漫画可属于多个收藏夹
     */
    int createJmFavoriteAlbum(@Param("tableName") String tableName);


    int createSendLikeRecord(@Param("tableName") String tableName);

    int createDictionary(@Param("tableName") String tableName);

    int createGroupInfo(@Param("tableName") String tableName);

    /**
     * 群成员表
     * @param tableName
     * @return
     */
    int createGroupMember(@Param("tableName") String tableName);

    int createFriend(@Param("tableName") String tableName);

    int createSystemLog(@Param("tableName") String tableName);

    /**
     * 机器人QQ在线/离线记录表
     * @param tableName
     * @return
     */
    int createBotOnlineRecord(@Param("tableName") String tableName);

    /**
     * 订阅推送表
     * @param tableName
     * @return
     */
    int createBilibiliSubscribe(@Param("tableName") String tableName);

    /**
     * b站视频信息表
     * @param tableName
     * @return
     */
    int createBilibiliVideo(@Param("tableName") String tableName);

    int createAiSession(@Param("tableName") String tableName);

    int createAiMessage(@Param("tableName") String tableName);

    int createAiUsage(@Param("tableName") String tableName);

    int createAiMemory(@Param("tableName") String tableName);

    int createChatSummary(@Param("tableName") String tableName);
}
