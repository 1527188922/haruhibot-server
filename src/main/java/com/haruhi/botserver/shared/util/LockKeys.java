package com.haruhi.botserver.shared.util;

/**
 * 锁 key 的统一拼装。
 * <p>
 * 同一份资源如果在两处拼出不同的 key，互斥就形同不存在：例如 Long 与字符串混用
 * （{@code "123"} 与 {@code 123}）、前后空格、大小写不一致。所以锁 key 一律从这里产出。
 * <p>
 * 格式约定 {@code feature:scope:id}：
 * <ul>
 *     <li>feature 表示业务资源类别，用常量字符串，不要拼用户输入；</li>
 *     <li>id 部分必须包含 selfId——多开时同一个群号在不同 bot 上是两份独立资源，
 *     漏掉 selfId 会让两个号互相卡住；</li>
 *     <li>id 只用内部主键（群号、QQ、bvid 等），不要用消息原文或标题：既会拖累哈希分桶，
 *     也会让「同一资源」因为标题变化而被拆成两个 key。</li>
 * </ul>
 * null 统一落成字面量 {@code null}：宁可让互斥范围略微放大，也不要因为 NPE 打断指令处理。
 */
public final class LockKeys {

    private static final String SEP = ":";
    private static final String NULL_PART = "null";

    private LockKeys() {
    }

    /**
     * 按 {@code feature:part1:part2...} 拼装
     *
     * @param feature 业务资源类别，不能为空白
     * @param parts   资源标识，按稳定顺序传入
     */
    public static String of(String feature, Object... parts) {
        if (feature == null || feature.isBlank()) {
            throw new IllegalArgumentException("锁 key 的业务前缀不能为空");
        }
        StringBuilder builder = new StringBuilder(feature);
        if (parts != null) {
            for (Object part : parts) {
                builder.append(SEP).append(part == null ? NULL_PART : part);
            }
        }
        return builder.toString();
    }

    /**
     * 导出群聊记录：同一群在同一个 bot 上同时只允许一个导出任务
     */
    public static String chatRecordExport(Long selfId, Long groupId) {
        return of("chatrecord:export", selfId, groupId);
    }

    /**
     * 群词云：同一群在同一个 bot 上同时只允许一个生成任务。
     * 带日期是为了让前一天卡住的任务不阻塞今天的新任务。
     */
    public static String wordCloud(Long selfId, Long groupId, String dateKey) {
        return of("wordcloud", selfId, groupId, dateKey);
    }

    /**
     * 群聊总结：同一个群、同一个 bot、同一份总结日期同时只允许一个生成任务。
     * 带日期是为了让昨天卡住的任务不阻塞今天的新总结。
     */
    public static String chatSummary(Long selfId, Long groupId, String summaryDate) {
        return of("chatsummary", selfId, groupId, summaryDate);
    }

    /**
     * 动态表 DDL：同一张表同时只允许一个线程建表/建索引。
     * <p>
     * 聊天记录按群/私聊分表，表名由群号拼出来，所以这里的 id 就是表名本身（已含群号）。
     * 前缀必须保留：{@link com.haruhi.botserver.infrastructure.concurrent.KeyedLock} 是全局静态锁表，
     * 前缀保证不会与其它业务的 key 撞上。
     */
    public static String sqliteDdl(String tableName) {
        return of("sqlite:ddl", tableName);
    }

    /**
     * 运行期状态全量重载：清内存缓存 + 重读配置 + 从库重建。
     * <p>
     * <b>全局单键，刻意不带 selfId</b>：多开时所有 bot 共用同一份配置快照和同一份回复/词条缓存，
     * 按 bot 拆 key 会让两个号同时重载同一批静态缓存。调用方：bot 的「刷新缓存」命令、
     * WebUI 配置页的「重新加载全部配置」、WebUI 词条页的「刷新」（词条缓存是全量刷新的子集，
     * 拆成两个 key 就等于允许子集与全量同时改同一份缓存）。
     */
    public static String systemReload() {
        return of("system:reload");
    }

    /**
     * 千问会话：同一个 bot 的同一个群/私聊同时只允许一轮对话在跑。
     * <p>
     * 群聊与私聊分开（{@code g}/{@code u} 前缀），避免同一号码的群聊 key 与私聊 key 撞上。
     */
    public static String aiQianwen(Long selfId, Long groupId, Long userId) {
        return of("ai:qianwen", selfId, groupId == null ? "u" + userId : "g" + groupId);
    }

    /**
     * B站视频下载：同一个 bvid+cid 在群消息链路与 WebUI 链路之间共用这一个 key，
     * 否则两条链路会同时往同一个目标文件写。
     */
    public static String bilibiliVideo(String bvid, Long cid) {
        return of("bilibili:video", bvid, cid);
    }

    /**
     * B站视频上传：同一条视频同时只允许一个上传请求，
     * 先上传完成后QQ侧已有该文件，后续请求可直接秒传。
     * 与下载锁分开，避免上传持锁期间阻塞 WebUI 下载链路。
     */
    public static String bilibiliVideoUpload(String bvid, Long cid) {
        return of("bilibili:videoUpload", bvid, cid);
    }

    /**
     * B站弹幕词云：同一个视频在同一个会话里同时只生成一份。
     */
    public static String bilibiliBulletWordCloud(String bvid, Long id) {
        return of("bilibili:bulletWordCloud", bvid, id);
    }

    /**
     * pixiv 轮播发送：同一个群/私聊同时只发一轮（每轮几十张图，重复触发纯属浪费）。
     */
    public static String pixivRoundSend(Long selfId, Long groupId, Long userId) {
        return of("pixiv:roundSend", selfId, groupId == null ? "u" + userId : "g" + groupId);
    }

    /**
     * x推文解析：同一条推文同时只允许一个解析任务（解析+下载耗时较长，重复触发纯属浪费）。
     * <p>
     * <b>全局单键，刻意不带 selfId</b>：多开时两个 bot 在同一个群收到同一条推文链接，只需一个 bot 解析发送。
     */
    public static String xTweetParse(String tweetId) {
        return of("xparse:tweet", tweetId);
    }

    /**
     * 微博解析：同一条微博同时只允许一个解析任务（接口请求+媒体下载耗时较长，重复触发纯属浪费）。
     * <p>
     * <b>全局单键，刻意不带 selfId</b>：多开时两个 bot 在同一个群收到同一条微博链接，只需一个 bot 解析发送。
     */
    public static String weiboParse(String id) {
        return of("weiboparse:status", id);
    }
}
