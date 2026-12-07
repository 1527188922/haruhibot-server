package com.haruhi.botserver.shared.util;

import java.util.List;
import java.util.Map;

/**
 * 一次正则匹配的结果，由 {@link RegexUtil} 构造。
 * <p>
 * 不可变值对象，只持有匹配结果，不持有 {@link java.util.regex.Matcher}——
 * {@code Matcher} 有内部状态且不可跨线程，而匹配结果经常要传到线程池里使用。
 * <p>
 * 三类读取方式：
 * <ul>
 *     <li>捕获组：{@link #group(int)} / {@link #group(String)} / {@link #groups()}</li>
 *     <li>类型化参数：{@link #intGroup(int)} / {@link #longGroup(int)} / {@link #enumGroup(int, Class)}，
 *         转换失败返回 null，不抛异常</li>
 *     <li>位置派生：{@link #rest()} / {@link #restTrimmed()} / {@link #before()} / {@link #restSplit(String)}，
 *         用来取代 {@code replaceFirst} 和 {@code substring(indexOf(...))}</li>
 * </ul>
 *
 * @see RegexUtil
 * @see RegexFlag
 */
public final class RegexMatch {

    /** 原始输入（归一化之前）。 */
    private final String original;

    /** 实际参与匹配的文本（NORMALIZE / TRIM 之后）。 */
    private final String input;

    /** group(0)。 */
    private final String value;

    private final int start;

    private final int end;

    /** group(1..n)，未参与匹配的可选组为 null。 */
    private final List<String> groups;

    /** 命名组名称到捕获组下标的映射，来自编译期解析。 */
    private final Map<String, Integer> namedGroups;

    RegexMatch(String original, String input, String value, int start, int end,
               List<String> groups, Map<String, Integer> namedGroups) {
        this.original = original;
        this.input = input;
        this.value = value;
        this.start = start;
        this.end = end;
        this.groups = groups;
        this.namedGroups = namedGroups;
    }

    /* ==================== 捕获组 ==================== */

    /**
     * 整个匹配到的文本，即 group(0)。
     */
    public String value() {
        return value;
    }

    /**
     * 按下标取捕获组。
     * <p>
     * {@code index == 0} 返回整个匹配；{@code 1..n} 返回对应捕获组。
     * 越界、或该可选组未参与匹配时返回 null，不抛 {@link IndexOutOfBoundsException}——
     * handler 里大量写法是"取不到就当没匹配"，抛异常只会变成 dispatcher 里的一行 error 日志。
     *
     * @param index 捕获组下标，0 表示整个匹配
     * @return 捕获组内容，取不到返回 null
     */
    public String group(int index) {
        if (index == 0) {
            return value;
        }
        if (index < 0 || index > groups.size()) {
            return null;
        }
        return groups.get(index - 1);
    }

    /**
     * 按下标取捕获组，取不到时返回默认值。
     */
    public String group(int index, String defaultValue) {
        String v = group(index);
        return v != null ? v : defaultValue;
    }

    /**
     * 按名称取命名捕获组，例如正则里的 {@code (?<year>\d{4})} 用 {@code group("year")} 取。
     *
     * @param name 命名组名称
     * @return 捕获组内容；名称不存在或未参与匹配时返回 null
     */
    public String group(String name) {
        if (name == null) {
            return null;
        }
        Integer index = namedGroups.get(name);
        return index == null ? null : group(index);
    }

    /**
     * 捕获组是否存在且非空串。
     */
    public boolean hasGroup(int index) {
        String v = group(index);
        return v != null && !v.isEmpty();
    }

    /**
     * 捕获组数量，不含 group(0)。
     */
    public int groupCount() {
        return groups.size();
    }

    /**
     * 全部捕获组（group 1..n），未参与匹配的位置为 null。
     */
    public List<String> groups() {
        return groups;
    }

    /* ==================== 类型化读取 ==================== */

    /**
     * 按下标取整数，会先 strip 再解析。
     * <p>
     * 非数字、溢出、越界、组未参与匹配，一律返回 null，不抛异常。
     * 负数会被正常解析（返回 -5），需要正数约束请在正则里用 {@code [1-9]\d*}。
     */
    public Integer intGroup(int index) {
        String v = group(index);
        if (v == null) {
            return null;
        }
        try {
            return Integer.valueOf(v.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 按下标取整数，解析失败时返回默认值。
     */
    public int intGroup(int index, int defaultValue) {
        Integer v = intGroup(index);
        return v != null ? v : defaultValue;
    }

    /**
     * 按下标取长整数，规则同 {@link #intGroup(int)}。
     */
    public Long longGroup(int index) {
        String v = group(index);
        if (v == null) {
            return null;
        }
        try {
            return Long.valueOf(v.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 按下标取长整数，解析失败时返回默认值。
     */
    public long longGroup(int index, long defaultValue) {
        Long v = longGroup(index);
        return v != null ? v : defaultValue;
    }

    /**
     * 按下标取枚举，先按 {@link Enum#name()} 忽略大小写匹配，再按 {@link Object#toString()} 匹配。
     * <p>
     * 匹配不到返回 null。
     *
     * @param index 捕获组下标
     * @param type  枚举类型
     */
    public <E extends Enum<E>> E enumGroup(int index, Class<E> type) {
        String v = group(index);
        if (v == null || type == null) {
            return null;
        }
        String target = v.strip();
        if (target.isEmpty()) {
            return null;
        }
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equalsIgnoreCase(target) || constant.toString().equalsIgnoreCase(target)) {
                return constant;
            }
        }
        return null;
    }

    /* ==================== 位置派生 ==================== */

    /**
     * 匹配结束位置之后的剩余文本，等价于 {@code input.substring(end)}。
     * <p>
     * 这是本工具最主要的收益点，用来取代 {@code replaceFirst(cmd, "")} 和
     * {@code substring(indexOf("答") + 1)} 这类靠字符位置猜边界的写法。
     * <p>
     * {@code command()} 已经把命令与参数之间的空白吃掉了，所以这里返回的剩余文本
     * 不会以空格（含全角空格）开头。若匹配本身没到末尾，剩余部分可能带尾随空白，
     * 需要干净结果时用 {@link #restTrimmed()}。
     *
     * @return 剩余文本，匹配到末尾时返回空串
     */
    public String rest() {
        if (end >= input.length()) {
            return "";
        }
        return input.substring(end);
    }

    /**
     * 剩余文本去掉首尾空白，使用 {@link String#strip()} 而非 {@code trim()}。
     * <p>
     * 区别在 U+3000 全角空格：{@code trim()} 只处理 U+0020 及以下，中文输入法打的
     * 全角空格会残留，导致后续按空格切参数时错位。
     */
    public String restTrimmed() {
        return rest().strip();
    }

    /**
     * 剩余文本是否非空白。
     */
    public boolean hasRest() {
        return !restTrimmed().isEmpty();
    }

    /**
     * 匹配起始位置之前的文本，等价于 {@code input.substring(0, start)}。
     */
    public String before() {
        if (start <= 0) {
            return "";
        }
        return input.substring(0, start);
    }

    /**
     * 把剩余文本按分隔符切开，逐项 strip 并过滤空项。
     * <p>
     * 用于 {@code pixr 白丝,黑丝} 这类多参数场景。剩余文本为空时返回空列表，
     * 不会像 {@code "".split(",")} 那样返回含一个空串的数组。
     *
     * @param delimiterRegex 分隔符正则，例如 {@code "[,，]"}
     */
    public List<String> restSplit(String delimiterRegex) {
        String rest = restTrimmed();
        if (rest.isEmpty()) {
            return List.of();
        }
        return java.util.Arrays.stream(rest.split(delimiterRegex))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /**
     * 把剩余文本整体当整数解析。
     * <p>
     * 用于 {@code command("jm", "jm123456")} 这类"命令后面整段就是参数"的场景，
     * 省掉手写 {@code Integer.parseInt(m.restTrimmed())} 和 try/catch。
     * <p>
     * 注意 {@code command()} 用的是非捕获组，{@link #intGroup(int)} 取不到别名之后的数字，
     * 这种场景必须用本方法或 {@code match()} 配捕获组。
     *
     * @return 解析结果；剩余文本为空、非数字或溢出时返回 null
     */
    public Integer intRest() {
        String rest = restTrimmed();
        if (rest.isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(rest);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 把剩余文本整体当长整数解析，规则同 {@link #intRest()}。
     */
    public Long longRest() {
        String rest = restTrimmed();
        if (rest.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(rest);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /* ==================== 原始输入 ==================== */

    /**
     * 原始输入，即调用方传进来的文本，未做任何归一化或 trim。
     * <p>
     * 用于需要回显用户原文的场景（"你搜的是 xxx"），或 NORMALIZE 开启后要拿回全角写法。
     */
    public String original() {
        return original;
    }

    /**
     * 实际参与匹配的文本，即 NORMALIZE / TRIM 之后的字符串。
     * {@link #rest()}、{@link #before()} 的偏移量都相对它。
     */
    public String input() {
        return input;
    }

    /**
     * 匹配起始下标，相对 {@link #input()}。
     */
    public int start() {
        return start;
    }

    /**
     * 匹配结束下标（不含），相对 {@link #input()}。
     */
    public int end() {
        return end;
    }

    @Override
    public String toString() {
        return "RegexMatch{value='" + value + "', rest='" + rest() + "', groups=" + groups + '}';
    }
}
