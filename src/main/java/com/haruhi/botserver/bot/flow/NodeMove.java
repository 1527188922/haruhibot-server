package com.haruhi.botserver.bot.flow;

/**
 * 会话游标的移动方式。
 * <p>
 * 引擎里只有一件事：一个节点执行完，把「游标」赋值成某个节点。
 * 游标的含义是「下一条消息在这棵子树里找候选」——候选永远是 {@code 游标.children()}，
 * 所以下面这些取值本质上都是"给游标赋值"的不同写法，没有第二套推进逻辑：
 * <ul>
 *     <li>{@link #NONE}：没有节点匹配，引擎不碰会话</li>
 *     <li>{@link #KEEP}：游标不动（对应 {@code NodeResult.stay()}）</li>
 *     <li>{@link #SELF}：游标 = 刚执行完的节点，下一条消息看它的子节点（对应 {@code next()}）</li>
 *     <li>{@link #PARENT}：游标 = 当前游标节点的父节点，回上一层（对应 {@code back()}）</li>
 *     <li>{@link #TO_NODE}：游标 = 指定节点，直接进入它的子层（对应 {@code enter(id)}）</li>
 *     <li>{@link #TO_PARENT_OF}：游标 = 指定节点的父节点，下一条消息执行"指定节点"那一层（对应 {@code jump(id)}）</li>
 *     <li>{@link #CLEAR}：清空游标，会话结束，下一条消息重新从根节点开始（对应 {@code end()}）</li>
 * </ul>
 * 跳转（{@link #TO_NODE} / {@link #TO_PARENT_OF}）不要求目标与当前节点有父子关系，
 * 跨越分支、回到公共节点都可以，这是 {@code jump/enter} 存在的意义。
 */
public enum NodeMove {

    /** 没有节点匹配 */
    NONE,

    /** 游标不动 */
    KEEP,

    /** 游标 = 命中的节点 */
    SELF,

    /** 游标 = 当前游标的父节点 */
    PARENT,

    /** 游标 = 指定节点 */
    TO_NODE,

    /** 游标 = 指定节点的父节点 */
    TO_PARENT_OF,

    /** 清空游标，会话结束 */
    CLEAR

}
