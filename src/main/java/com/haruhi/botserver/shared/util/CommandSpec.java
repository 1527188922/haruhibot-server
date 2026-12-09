package com.haruhi.botserver.shared.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一条命令的匹配规格：命令别名 + 参数数量 + 每一段参数的校验规则。
 * <p>
 * 存在的理由：{@code prefixArgs} 只负责"切出参数"，参数到底合不合法散落在各个 handler 里
 * （手写白名单、{@code try { Long.parseLong } catch}、以及注释里声称有正则但实际没有的校验）。
 * 把这三件事收进一个不可变规格，handler 侧只剩一个静态常量 + 一行调用。
 * <p>
 * 规格是 {@code static final} 常量，因此别名列表、分隔正则、{@link ArgSpec} 里的
 * {@link Pattern} 都只构建一次；匹配热路径上没有正则编译、没有 {@code split("|")}、
 * 没有字符串重复切分。
 *
 * <h3>用法</h3>
 * <pre>{@code
 * private static final CommandSpec JM = CommandSpec.aliases("jm|禁漫")
 *         .argCountAny(1, 2)
 *         .arg(0, ArgSpec.any())                  // 数字 aid 或中文搜索词，都要放行
 *         .arg(1, ArgSpec.oneOf("zip", "pdf"))    // 原来手写的白名单
 *         .usage("jm 本子id [zip|pdf]");
 *
 * MatchResult<List<String>> r = CommandUtil.matchCommand(text, JM);
 * }</pre>
 *
 * <h3>语义约定</h3>
 * <ul>
 *     <li><b>参数数量</b>：设了就必须满足，否则算未命中（返回 {@code fail} 而不是 {@code unmatched}）。
 *         {@link #argCount(int)} 是严格相等；{@link #argCountAny(int...)} /
 *         {@link #argCountBetween(int, int)} 用于"1 个或 2 个"这种多种合法形态。</li>
 *     <li><b>按下标对应</b>：第 i 个 {@link ArgSpec} 校验第 i 个参数。规则比参数多，多余的规则不生效；
 *         规则比参数少，后面的参数不校验。这里是宽松的——{@code argCount} 与 {@code arg} 的
 *         设置次序不确定，构造期没法可靠判断"规则数超出数量上限"，与其抛一个可能误伤的异常，
 *         不如按调用方显式写下的下标执行。</li>
 *     <li><b>不校验</b>：某一段不写、或写 {@link ArgSpec#any()}，就不校验。中间想跳过某一段时
 *         必须显式写 {@code any()} 占位，因为规则是按<b>下标</b>对齐的，省略会整体错位。</li>
 *     <li><b>别名</b>：忽略大小写；自动按长度降序排列，长的先试。否则"导出聊天"会把
 *         "导出聊天记录excel"抢先吃掉，剩下"记录excel"再去解析数字必然失败。</li>
 *     <li><b>整段取值</b>：默认按空白切参数；{@link #restAsText()} 让剩余文本整体成为
 *         唯一参数，用于"正文就是一句自然语言"的命令（千问这类）。数量与校验规则不受影响。</li>
 * </ul>
 *
 * @see ArgSpec
 * @see CommandUtil#matchCommand(String, CommandSpec)
 */
public final class CommandSpec {

    /**
     * 默认参数分隔符：所有空白 + 全角空格。
     * <p>
     * Java 的 {@code \s} 不覆盖 U+3000（中文输入法打的全角空格），
     * 而原先的 {@code split(" ")} 更是只认半角空格：
     * {@code "jm　123"} 会切出一个 {@code "\u3000123"} 当参数，后面查库必然查不到。
     * 顺手把 tab 也并进来，让"从别处复制过来的命令"能正常用。
     */
    public static final String DEFAULT_SEPARATOR = "[\\s\\u3000]+";

    private final List<String> aliases;

    /** 参数数量判定，null 表示不限。 */
    private final java.util.function.IntPredicate countMatcher;

    /** 数量要求的文字描述，用于拼提示语："2 个" / "1 或 2 个" / "1~3 个"。 */
    private final String countDesc;

    private final List<ArgSpec> argSpecs;

    private final Pattern separator;

    private final boolean trimInput;

    /** 用法提示，失败信息会拼上"用法：xxx"。 */
    private final String usage;

    /** 剩余文本整体作为一个参数，不做空白切分，见 {@link #restAsText()}。 */
    private final boolean restAsText;

    private CommandSpec(List<String> aliases, java.util.function.IntPredicate countMatcher,
                        String countDesc, List<ArgSpec> argSpecs, Pattern separator,
                        boolean trimInput, String usage, boolean restAsText) {
        this.aliases = aliases;
        this.countMatcher = countMatcher;
        this.countDesc = countDesc;
        this.argSpecs = argSpecs;
        this.separator = separator;
        this.trimInput = trimInput;
        this.usage = usage;
        this.restAsText = restAsText;
    }

    /* ==================== 工厂 ==================== */

    /**
     * 用竖线分隔的别名串创建规格，例如 {@code "jm|禁漫"}。
     * <p>
     * 拼接一个 {@code "|"} 会把所有别名一次性声明完，比传可变数组更不容易写错。
     */
    public static CommandSpec aliases(String pipeSeparated) {
        return aliases(pipeSeparated == null ? new String[0] : pipeSeparated.split("\\|"));
    }

    /**
     * 用别名数组创建规格。
     * <p>
     * 别名会先 strip、去空、去重，再按长度降序排列——这一步是规格存在的价值之一：
     * 每个 handler 自己排一遍容易漏，漏了就出现"短别名吃掉长别名"的静默失效。
     */
    public static CommandSpec aliases(String... aliases) {
        List<String> normalized = aliases == null
                ? List.of()
                : Arrays.stream(aliases)
                        .filter(Objects::nonNull)
                        .map(String::strip)
                        .filter(s -> !s.isEmpty())
                        .distinct()
                        .sorted(Comparator.comparingInt(String::length).reversed())
                        .toList();
        return new CommandSpec(normalized, null, null, List.of(),
                Pattern.compile(DEFAULT_SEPARATOR), true, null, false);
    }

    /* ==================== 参数数量 ==================== */

    /**
     * 参数数量必须<b>严格等于</b> expected，多一个少一个都算未命中。
     * <p>
     * 只发命令、不带参数时参数数量为 0，所以"命令后面必须跟一个参数"要写 {@code argCount(1)}。
     */
    public CommandSpec argCount(int expected) {
        if (expected < 0) {
            throw new IllegalArgumentException("参数数量不能为负: " + expected);
        }
        return new CommandSpec(aliases, n -> n == expected, expected + " 个",
                argSpecs, separator, trimInput, usage, restAsText);
    }

    /**
     * 参数数量必须是给定值之一，用于"1 个或 2 个"这种多种合法形态。
     * <p>
     * 传空数组等价于不限数量。
     */
    public CommandSpec argCountAny(int... allowed) {
        if (allowed == null || allowed.length == 0) {
            return new CommandSpec(aliases, null, null, argSpecs, separator, trimInput, usage, restAsText);
        }
        int[] sorted = Arrays.stream(allowed).distinct().sorted().toArray();
        java.util.function.IntPredicate matcher = n -> {
            for (int v : sorted) {
                if (v == n) {
                    return true;
                }
            }
            return false;
        };
        String desc = sorted.length == 1
                ? sorted[0] + " 个"
                : String.join(" 或 ", Arrays.stream(sorted).mapToObj(String::valueOf).toList()) + " 个";
        return new CommandSpec(aliases, matcher, desc, argSpecs, separator, trimInput, usage, restAsText);
    }

    /** 参数数量在 min~max 之间（含两端）。 */
    public CommandSpec argCountBetween(int min, int max) {
        if (min < 0 || min > max) {
            throw new IllegalArgumentException("参数数量区间非法: " + min + "~" + max);
        }
        return new CommandSpec(aliases, n -> n >= min && n <= max, min + "~" + max + " 个",
                argSpecs, separator, trimInput, usage, restAsText);
    }

    /* ==================== 每段规则 ==================== */

    /**
     * 设置第 index 段参数的校验规则。
     * <p>
     * 下标从 0 开始，中间空缺的位置自动补 {@link ArgSpec#any()}，所以可以只给第 2 段配规则：
     * {@code .arg(1, ArgSpec.oneOf("zip", "pdf"))}，第 1 段自然是不校验。
     *
     * @param index   参数下标，从 0 开始
     * @param argSpec 规则，传 null 等价于 {@link ArgSpec#any()}
     */
    public CommandSpec arg(int index, ArgSpec argSpec) {
        if (index < 0) {
            throw new IllegalArgumentException("参数下标不能为负: " + index);
        }
        List<ArgSpec> copy = new ArrayList<>(argSpecs);
        while (copy.size() <= index) {
            copy.add(ArgSpec.any());
        }
        copy.set(index, argSpec == null ? ArgSpec.any() : argSpec);
        return new CommandSpec(aliases, countMatcher, countDesc, List.copyOf(copy),
                separator, trimInput, usage, restAsText);
    }

    /* ==================== 其他选项 ==================== */

    /**
     * 设置失败提示里附带的用法说明，例如 {@code "jm 本子id [zip|pdf]"}。
     * <p>
     * 只影响 {@code MatchResult} 的 msg，不影响是否命中；要不要把它回给用户由 handler 决定
     * （{@code MessageDispatcher} 只看返回值，不会自动发送 msg）。
     */
    public CommandSpec usage(String usage) {
        return new CommandSpec(aliases, countMatcher, countDesc, argSpecs, separator, trimInput, usage, restAsText);
    }

    /** 换一个参数分隔正则，默认 {@link #DEFAULT_SEPARATOR}。 */
    public CommandSpec separator(String separatorRegex) {
        return new CommandSpec(aliases, countMatcher, countDesc, argSpecs,
                Pattern.compile(separatorRegex), trimInput, usage, restAsText);
    }

    /**
     * 匹配前是否先 strip 掉输入首尾空白，默认是。
     * <p>
     * 聊天里"前面多打一个空格"很常见，严格不命中只会让命令静默失效、用户以为机器人坏了。
     * 需要原样匹配（保留首尾空白做校验）时关掉。
     */
    public CommandSpec trimInput(boolean trimInput) {
        return new CommandSpec(aliases, countMatcher, countDesc, argSpecs, separator, trimInput, usage, restAsText);
    }

    /**
     * 剩余文本<b>整体</b>作为一个参数，不按空白切分。
     * <p>
     * 默认是"去掉别名后按 {@code separator} 切参数"，这对 {@code jm 123 zip} 这种
     * 固定形态的命令是对的，但对"正文本身就是一个自然语句"的命令是错的：
     * 千问的 {@code qw 帮我写个冒泡排序 加点注释} 会被切成两个参数，
     * handler 再拼回去就得猜原来有几个空格、有没有换行——拼不回来的。
     * <p>
     * 开启后：剩余文本只做 {@code strip()}（首尾空白，含全角空格），然后作为一个元素返回；
     * 剩余为空时返回空列表，与"这条命令不带参数"同形。
     * <p>
     * <b>与数量/校验正交</b>，这一点是刻意的：{@link #argCount(int)} 和
     * {@link #arg(int, ArgSpec)} 照旧生效，只是永远只有下标 0 这一个参数。
     * 于是"必须写正文"写成 {@code argCount(1)}（正文为空时返回 {@code fail} + 用法提示，
     * 而不是静默不命中），"正文别超长"写成 {@code arg(0, ArgSpec.any().maxLen(2000))}。
     * <p>
     * 两点注意：
     * <ul>
     *     <li>{@code separator} 在这个模式下不再参与切分，这条命令里写它没有意义；</li>
     *     <li>别在这段上用 {@link ArgSpec#numeric()} / {@link ArgSpec#oneOf(String...)}——
     *         整句自然语言几乎必然校验失败。</li>
     * </ul>
     * <p>
     * 框架<b>不做</b>别名边界检查：{@code "qw"} 会命中 {@code "qwer ..."}。
     * 短别名（尤其中英混排里的两字母别名）务必自己起得足够独特，
     * 一旦命中框架就认为"这就是这条命令"。
     */
    public CommandSpec restAsText() {
        return new CommandSpec(aliases, countMatcher, countDesc, argSpecs, separator, trimInput, usage, true);
    }

    /* ==================== 包内访问 ==================== */

    List<String> aliases() {
        return aliases;
    }

    List<ArgSpec> argSpecs() {
        return argSpecs;
    }

    Pattern separator() {
        return separator;
    }

    boolean trimInput() {
        return trimInput;
    }

    /**
     * 包内读取用 {@code is} 前缀：{@code public CommandSpec restAsText()} 已经是 builder，
     * 同名同参的 boolean 取值方法会构成重复定义（Java 不允许只靠返回类型区分重载）。
     */
    boolean isRestAsText() {
        return restAsText;
    }

    boolean acceptsCount(int actual) {
        return countMatcher == null || countMatcher.test(actual);
    }

    String countFailMsg(int actual) {
        String msg = "参数数量不对：应为 " + countDesc + "，实际 " + actual + " 个";
        return usage == null ? msg : msg + "。用法：" + usage;
    }

    String argFailMsg(int index, String value, ArgSpec argSpec, String reason) {
        String subject = argSpec.label() == null
                ? "第" + (index + 1) + "个参数[" + value + "]"
                : "参数[" + argSpec.label() + "=" + value + "]";
        String msg = subject + "不合法：" + reason;
        return usage == null ? msg : msg + "。用法：" + usage;
    }

    @Override
    public String toString() {
        return "CommandSpec{aliases=" + aliases
                + (countDesc != null ? ", count=" + countDesc : "")
                + (restAsText ? ", restAsText" : "")
                + ", argSpecs=" + argSpecs + '}';
    }
}
