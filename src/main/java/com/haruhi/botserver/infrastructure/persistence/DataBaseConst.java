package com.haruhi.botserver.infrastructure.persistence;

public class DataBaseConst {

    public static final String JDBC_URL_TEMPLATE = "jdbc:mysql://{0}:{1}/{2}?useUnicode=true&characterEncoding=utf-8&useSSL=false";


    // bot数据源名称
    public final static String DATA_SOURCE_MASTER = "master";
    public final static String SQLITE_DATABASE_FILE_NAME = "haruhibot_server.db";
    public static final String SQLITE_DEFAULT_JDBC_URL = "jdbc:sqlite::resource:data/"+SQLITE_DATABASE_FILE_NAME;
    // mysql系统数据源名称
    public final static String DATA_SOURCE_MYSQL_SYSTEM = "mysql_system";
    public final static String DATA_SOURCE_MYSQL = "mysql";

    // 聊天历史
    public final static String T_CHAT_RECORD = "t_chat_record";
    public final static String T_CHAT_RECORD_EXTEND = "t_chat_record_extend";

    public final static String T_CHAT_RECORD_EXTEND_V2 = "t_chat_record_extend_v2";

    // 群聊天记录表前缀
    public final static String T_CHAT_RECORD_GROUP_PREFIX = "t_chat_record_group_";
    public final static String T_CHAT_RECORD_PRIVATE_PREFIX = "t_chat_record_private_";
    // 话术
    public final static String T_CUSTOM_REPLY = "t_custom_reply";
    // 戳一戳回复表
    public final static String T_POKE_REPLY = "t_poke_reply";
    // 词条
    public final static String T_WORD_STRIP = "t_word_strip";
    // pixiv 图库表
    public final static String T_PIXIV = "t_pixiv";
    public final static String T_JM_ALBUM = "t_jm_album";
    public final static String T_JM_CHAPTER_IMAGE = "t_jm_chapter_image";
    // JM收藏夹（文件夹）与收藏夹-漫画关联表，同一漫画可属于多个收藏夹
    public final static String T_JM_FAVORITE = "t_jm_favorite";
    public final static String T_JM_FAVORITE_ALBUM = "t_jm_favorite_album";
    public final static String T_SEND_LIKE_RECORD = "t_send_like_record";
    public final static String T_DICTIONARY = "t_dictionary";
    public final static String T_GROUP_INFO = "t_group_info";
    // 群成员表
    public final static String T_GROUP_MEMBER = "t_group_member";
    public final static String T_FRIEND = "t_friend";
    public final static String T_SYSTEM_LOG = "t_system_log";
    // 机器人QQ在线/离线记录（meta_event lifecycle）
    public final static String T_BOT_ONLINE_RECORD = "t_bot_online_record";
    // 订阅推送表（如b站直播开播推送）
    public final static String T_BILIBILI_SUBSCRIBE = "t_bilibili_subscribe";
    // b站视频信息表（调用 getVideoDetail 时按 bv+cid 入库）
    public final static String T_BILIBILI_VIDEO = "t_bilibili_video";

    // DeepSeek 群聊/私聊会话、消息、用量
    public final static String T_AI_SESSION = "t_ai_session";
    public final static String T_AI_MESSAGE = "t_ai_message";
    public final static String T_AI_USAGE = "t_ai_usage";
    public final static String T_AI_MEMORY = "t_ai_memory";

    // 群聊昨日总结缓存
    public final static String T_CHAT_SUMMARY = "t_chat_summary";

    public final static String SQLITE_SYS_T_SQLITE_SCHEMA = "sqlite_schema";
    public final static String SQLITE_SYS_T_SQLITE_SEQUENCE = "sqlite_sequence";

}
