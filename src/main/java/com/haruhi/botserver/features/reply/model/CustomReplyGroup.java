package com.haruhi.botserver.features.reply.model;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 管理端的「正则」视图对象：一个 regex 一条，不是数据库实体。
 * <p>
 * 库里没有"正则"这张表，一条正则等于 {@code regex} 相同的若干行（随机回复组），
 * 所以这里的主键就是 {@code regex} 字符串本身（前端做 row-key 也用它）。
 * <p>
 * 触发范围 / @机器人 / 群号在库里是<b>逐行</b>存的，同组不同行可以不一样（handler 是逐行校验的），
 * 因此组级只能给出"出现过的取值集合"和"是否混合"，不能当成组的单一属性去展示或编辑。
 */
@Data
public class CustomReplyGroup {

    /**
     * 正则表达式，同时充当这个分组的主键
     */
    private String regex;

    /**
     * 组内回复总条数（含禁用）
     */
    private Integer replyCount;

    /**
     * 组内启用中的条数（deleted=0）
     */
    private Integer enabledCount;

    /**
     * 组内最大的 id，用于"最近新增"排序
     */
    private Long maxId;

    /**
     * 组内出现过的消息类型，空值已归一为 text
     */
    private List<String> cqTypes = new ArrayList<>();

    /**
     * 组内出现过的触发范围，空值已归一为 all（群聊+私聊）
     */
    private List<String> messageTypes = new ArrayList<>();

    /**
     * 组内出现过的 @机器人 要求，空值已归一为 required
     */
    private List<String> atBotModes = new ArrayList<>();

    /**
     * 组内是否有任意一条限定了群号
     */
    private boolean hasGroupIds;

    /**
     * 群号是否混合：有的行限定了群、有的行没限定
     */
    private boolean groupIdsMixed;

    /**
     * 组内配置是否不一致（类型 / 范围 / @模式 / 群号任一维度出现多种取值）。
     * 为 true 时界面上要提示"混合"，否则用户会误以为整组是同一套配置
     */
    private boolean mixed;
}
