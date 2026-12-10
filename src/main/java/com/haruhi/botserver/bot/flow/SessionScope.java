package com.haruhi.botserver.bot.flow;

/**
 * 会话作用域：同一个流程的会话按什么粒度隔离。
 */
public enum SessionScope {

    /**
     * 按"某个 bot 的某个群/私聊里的某个人"隔离。
     * 同一个人在不同群互不影响，两个人之间互不影响——菜单式交互通常要这个。
     */
    USER,

    /**
     * 按"某个 bot 的某个群/私聊"隔离，群里所有人共享一个会话。
     * 适合群级别的公共流程（一起玩一局、一起投个票）。
     */
    GROUP

}
