package com.haruhi.botserver.shared.util;

/**
 * 正则匹配选项，配合 {@link RegexUtil} 使用。
 * <p>
 * 默认行为是<b>整串匹配</b>（对齐 {@link String#matches(String)}），
 * 需要子串匹配必须显式传 {@link #FIND}。
 * <p>
 * 大小写策略是不对称的，注意区分：
 * <ul>
 *     <li>正则类 API（{@code match} / {@code contains} / {@code findAll} / {@code matches}）
 *         默认<b>区分</b>大小写，需要不区分时传 {@link #IGNORE_CASE}。</li>
 *     <li>别名类 API（{@code command} / {@code matchesAny} / {@code startsWithAny}）
 *         固定<b>不区分</b>大小写，不受本枚举控制，也不提供开关。</li>
 * </ul>
 * 原因是 {@code CASE_INSENSITIVE} 会削弱 {@code [A-Z]} 这类格式校验——
 * {@code ^[A-Z]{3}$} 在不区分大小写时会放行 {@code abc}，而调用方通常意识不到。
 *
 * @see RegexUtil
 */
public enum RegexFlag {

    /**
     * 不区分大小写，等价于 {@code Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE}。
     * <p>
     * 只对正则类 API 有意义。别名类 API 已经固定不区分大小写。
     */
    IGNORE_CASE,

    /**
     * 子串匹配，等价于 {@link java.util.regex.Matcher#find()}。
     * <p>
     * 不传时走整串匹配，等价于 {@link java.util.regex.Matcher#matches()}。
     * {@code command()} 自带前缀语义，传了也会被忽略。
     */
    FIND,

    /**
     * {@code .} 匹配换行符，等价于 {@code Pattern.DOTALL}。
     * 用于跨行文本（比如整段聊天记录）。
     */
    DOT_ALL,

    /**
     * 多行模式，{@code ^} 和 {@code $} 匹配每行首尾，等价于 {@code Pattern.MULTILINE}。
     */
    MULTILINE,

    /**
     * 匹配前先对输入做 {@link String#strip()}。
     * <p>
     * 注意：开启后 {@link RegexMatch#before()}、{@link RegexMatch#rest()}
     * 以及 start/end 偏移量都相对<b>strip 后</b>的字符串，不对应原文。
     * {@link RegexMatch#original()} 仍返回原始输入。
     */
    TRIM,

    /**
     * 整个正则按字面量处理，等价于 {@code Pattern.LITERAL}。
     * <p>
     * 用于把用户输入当纯文本匹配的场景，例如自定义回复的触发词。
     * {@code command()} 不支持本选项——别名内部已经做过 {@code Pattern.quote}，
     * 再套一层 LITERAL 会破坏前缀结构，传了会抛 {@link IllegalArgumentException}。
     */
    LITERAL,

    /**
     * 输入为 null 或全空白时直接判不匹配，不做正则运算。
     * 用于避免 {@code ^$} 之类的空串正则误命中空白消息。
     */
    BLANK_UNMATCHED,

    /**
     * 匹配前对输入做 NFKC 归一化。
     * <p>
     * 一次解决四类全角问题：全角标点（{@code 群广播：} → {@code 群广播:}）、
     * 全角空格（U+3000 → U+0020）、全角字母数字（{@code ｊｍ１２３} → {@code jm123}）、
     * 以及 {@code ①②③} 这类兼容字符。
     * <p>
     * <b>它会改写输入</b>，所以 {@link RegexMatch#rest()} 返回的是归一化后的文本，
     * 偏移量也不对应原文。纯文本参数（歌名、词条内容）不要开，避免用户原文被悄悄改写。
     */
    NORMALIZE,

    /**
     * 命令别名后不允许紧跟 ASCII 字母，实现为 {@code (?![a-zA-Z])}。
     * <p>
     * 只对 {@code command()} 有意义。用于 {@code pix} / {@code pixr}、
     * {@code bt} / {@code btbtla} 这类<b>互为 ASCII 前缀</b>的命令组，
     * 避免短命令把长命令截走。
     * <p>
     * 汉字、数字、符号照常放行，所以 {@code pix白丝}、{@code pix123} 仍然命中。
     * 注意不要试图把汉字也放进排除集——那样中文参数会直接失效。
     */
    WORD_BOUNDARY

}
