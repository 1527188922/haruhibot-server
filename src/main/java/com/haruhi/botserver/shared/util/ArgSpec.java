package com.haruhi.botserver.shared.util;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * 单个参数的校验规格，由 {@link CommandSpec} 按参数下标持有。
 * <p>
 * 只做<b>形态校验</b>：长度、字符集、正则、候选值、自定义断言。
 * 不查库、不查缓存、不发网络请求——"这个 uid 是否存在""这个本子能不能下载"属于业务校验，
 * 应该留在 handler 里。把 IO 放进规格会让一次参数格式判断变成隐藏的网络调用，
 * 而且并发消息下规格对象得被复用，带状态或带副作用都会出事。
 * <p>
 * 不可变：所有 {@code with} 风格的写法都返回新对象，因此可以放心写成
 * {@code private static final} 常量被多线程共享。代价是构建期多几个对象，
 * 但那是一次性的（类加载时），匹配热路径上不会再创建。
 *
 * <h3>组合规则</h3>
 * 配置了哪几项就校验哪几项，全部通过才算通过；一项都没配置等价于 {@link #any()}：
 * <pre>{@code
 * ArgSpec.numeric()              // 只要求纯数字
 * ArgSpec.numeric(1, 6)          // 纯数字，且 1~6 个字符
 * ArgSpec.regex("[A-Za-z0-9]{8,25}")
 * ArgSpec.regex("[a-z]+").reason("只能是小写字母")
 * ArgSpec.oneOf("zip", "pdf")    // 候选值，忽略大小写
 * ArgSpec.numeric().label("页码").custom(v -> Integer.parseInt(v) <= 100, "不能超过 100 页")
 * }</pre>
 * 校验顺序固定为 长度 → 类型/正则/候选值 → 自定义，先便宜后贵，
 * 失败时返回"最先发现的那条"原因，提示语最具体。
 *
 * @see CommandSpec
 * @see CommandUtil#matchCommand(String, CommandSpec)
 */
public final class ArgSpec {

    /** 校验类型。每一项都由本类内置实现，调用方只需要声明，不需要自己写判断。 */
    public enum Kind {
        /** 不校验。 */
        ANY,
        /** 纯数字，{@code [0-9]+}，不含符号、小数点、负号，也不含全角数字。 */
        NUMERIC,
        /** 纯字母，{@code [A-Za-z]+}。 */
        ALPHA,
        /** 字母或数字，{@code [A-Za-z0-9]+}。 */
        ALNUM,
        /** 自定义正则，整串匹配（不需要自己写 ^ $）。 */
        REGEX,
        /** 候选值之一，忽略大小写。 */
        ONE_OF
    }

    private static final ArgSpec ANY = new ArgSpec(
            null, null, Kind.ANY, null, List.of(), null, null, null, null);

    /** 最少字符数（按 code point 计），null 表示不限。 */
    private final Integer minLen;

    /** 最多字符数（按 code point 计），null 表示不限。 */
    private final Integer maxLen;

    private final Kind kind;

    private final Pattern pattern;

    /** 候选值，保留原始写法用于提示语。 */
    private final List<String> candidates;

    private final Predicate<String> custom;

    /** 自定义断言专属的失败原因，只在该断言失败时使用。 */
    private final String customReason;

    /** 参数名，用于生成"参数[页码=9a]"这样的提示；null 时提示语用"第 N 个参数"。 */
    private final String label;

    /** 覆盖内置校验的失败原因，null 时用默认文案。 */
    private final String failReason;

    private ArgSpec(Integer minLen, Integer maxLen, Kind kind, Pattern pattern,
                    List<String> candidates, Predicate<String> custom, String customReason,
                    String label, String failReason) {
        this.minLen = minLen;
        this.maxLen = maxLen;
        this.kind = kind;
        this.pattern = pattern;
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
        this.custom = custom;
        this.customReason = customReason;
        this.label = label;
        this.failReason = failReason;
    }

    private ArgSpec copy(Integer minLen, Integer maxLen, Kind kind, Pattern pattern,
                         List<String> candidates, Predicate<String> custom, String customReason,
                         String label, String failReason) {
        return new ArgSpec(minLen, maxLen, kind, pattern, candidates, custom, customReason,
                label, failReason);
    }

    private static ArgSpec of(Kind kind) {
        return new ArgSpec(null, null, kind, null, List.of(), null, null, null, null);
    }

    /* ==================== 工厂 ==================== */

    /**
     * 这一段不校验。
     * <p>
     * 用单例而不是 {@code null}：{@code List.of()} 不接受 null 元素，
     * 放 null 既要换成可空列表，取用时又容易和"下标越界"混在一起排错。
     */
    public static ArgSpec any() {
        return ANY;
    }

    /** 必须是纯数字。 */
    public static ArgSpec numeric() {
        return of(Kind.NUMERIC);
    }

    /** 必须是纯数字，且长度在 min~max 之间。 */
    public static ArgSpec numeric(int minLen, int maxLen) {
        return of(Kind.NUMERIC).len(minLen, maxLen);
    }

    /** 必须是纯字母。 */
    public static ArgSpec alpha() {
        return of(Kind.ALPHA);
    }

    /** 必须是纯字母，且长度在 min~max 之间。 */
    public static ArgSpec alpha(int minLen, int maxLen) {
        return of(Kind.ALPHA).len(minLen, maxLen);
    }

    /** 必须是字母或数字。 */
    public static ArgSpec alnum() {
        return of(Kind.ALNUM);
    }

    /** 必须是字母或数字，且长度在 min~max 之间。 */
    public static ArgSpec alnum(int minLen, int maxLen) {
        return of(Kind.ALNUM).len(minLen, maxLen);
    }

    /**
     * 必须整串匹配给定正则。
     * <p>
     * 用 {@link java.util.regex.Matcher#matches()} 做整串匹配，不写 {@code ^...$} 也是整串；
     * 反过来要注意：这里是<b>整串</b>而不是"包含"，想匹配一部分请自己写 {@code .*xxx.*}。
     * <p>
     * 默认<b>区分大小写</b>。全局加上 {@code (?i)} 会把 {@code [A-Z]{3}} 这类校验悄悄削弱，
     * 所以大小写必须由每个参数自己决定：需要忽略时用 {@link #ignoreCase()}。
     *
     * @param regex 正则，非法正则会在这里直接抛 {@link java.util.regex.PatternSyntaxException}，
     *              让配置错误在启动期暴露，而不是等某条消息进来才炸
     */
    public static ArgSpec regex(String regex) {
        return new ArgSpec(null, null, Kind.REGEX, Pattern.compile(regex),
                List.of(), null, null, null, null);
    }

    /** 候选值之一，忽略大小写（命令别名本来就忽略大小写，参数沿用同一套直觉）。 */
    public static ArgSpec oneOf(String... values) {
        List<String> list = values == null
                ? List.of()
                : Arrays.stream(values).filter(Objects::nonNull).map(String::strip).toList();
        return new ArgSpec(null, null, Kind.ONE_OF, null, list, null, null, null, null);
    }

    /* ==================== 叠加配置 ==================== */

    /**
     * 追加一条自定义断言，失败文案用默认的"未通过校验"。
     * <p>
     * 刻意做成<b>实例方法</b>而不是静态工厂：写成 {@code ArgSpec.numeric().custom(p)} 时，
     * 断言要叠加在已有的"纯数字"之上。如果这里是静态方法，Java 允许经由实例调用静态方法，
     * 但返回的是一个<b>全新</b>的规格，会把已经配好的类型、长度、参数名全部丢掉，
     * 而且编译期不报错，只在运行时表现为"校验没生效"。
     */
    public ArgSpec custom(Predicate<String> predicate) {
        return custom(predicate, null);
    }

    /**
     * 追加一条自定义断言，失败时返回给定原因。
     * <p>
     * 这个原因<b>只</b>用于该断言失败；同一段上"长度不对""不是数字"仍走各自的内置文案，
     * 否则 {@code pix 9a} 会被提示成"不能超过 100 页"，与真实错误不符。
     * <p>
     * 断言只应做内存里的判断，不要访问数据库、缓存或网络：规格对象会被并发复用，
     * 且失败原因要求能一句话讲清，一旦掺进 IO，"不合法"和"服务挂了"会混成同一个结果。
     *
     * @param predicate 返回 true 表示通过
     * @param reason    失败原因，null 时用默认文案
     */
    public ArgSpec custom(Predicate<String> predicate, String reason) {
        return copy(minLen, maxLen, kind, pattern, candidates, predicate, reason, label, failReason);
    }

    /** 同时限制最小、最大字符数。 */
    public ArgSpec len(int minLen, int maxLen) {
        if (minLen < 0 || maxLen < 0) {
            throw new IllegalArgumentException("长度不能为负: " + minLen + "," + maxLen);
        }
        if (minLen > maxLen) {
            throw new IllegalArgumentException("最小长度不能大于最大长度: " + minLen + " > " + maxLen);
        }
        return copy(minLen, maxLen, kind, pattern, candidates, custom, customReason, label, failReason);
    }

    /** 只限制最小字符数。 */
    public ArgSpec minLen(int minLen) {
        return copy(minLen, maxLen, kind, pattern, candidates, custom, customReason, label, failReason);
    }

    /** 只限制最大字符数。 */
    public ArgSpec maxLen(int maxLen) {
        return copy(minLen, maxLen, kind, pattern, candidates, custom, customReason, label, failReason);
    }

    /** 正则改为忽略大小写；只对 {@link Kind#REGEX} 有效，其余类型返回自身。 */
    public ArgSpec ignoreCase() {
        if (kind != Kind.REGEX || pattern == null) {
            return this;
        }
        Pattern compiled = Pattern.compile(pattern.pattern(),
                pattern.flags() | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return copy(minLen, maxLen, kind, compiled, candidates, custom, customReason,
                label, failReason);
    }

    /** 给这一段起个名字，提示语会变成"参数[页码=9a]不合法：……"。 */
    public ArgSpec label(String label) {
        return copy(minLen, maxLen, kind, pattern, candidates, custom, customReason,
                label, failReason);
    }

    /**
     * 覆盖这一段<b>内置</b>校验的失败原因（长度、字符集、正则、候选值）。
     * <p>
     * 用于 {@code oneOf}、正则这类"默认文案说不清业务含义"的场景；
     * 只想改自定义断言的原因，用 {@link #custom(Predicate, String)} 的第二个参数。
     */
    public ArgSpec reason(String reason) {
        return copy(minLen, maxLen, kind, pattern, candidates, custom, customReason,
                label, reason);
    }

    /* ==================== 校验 ==================== */

    /**
     * 是否"什么都不校验"。
     * <p>
     * 没有长度、没有类型、没有自定义断言就是 any；{@link CommandUtil} 会跳过这类规则，
     * 省掉一次方法调用和若干次字符串比较。
     */
    public boolean isAny() {
        return kind == Kind.ANY && minLen == null && maxLen == null && custom == null;
    }

    /**
     * 校验一个参数。
     *
     * @param value 参数值
     * @return 通过返回 {@code null}；不通过返回可直接拼进提示语的原因，例如"必须是纯数字"
     */
    public String check(String value) {
        if (value == null) {
            return fallback("不能为空");
        }
        int length = value.codePointCount(0, value.length());
        if (minLen != null && maxLen != null) {
            if (length < minLen || length > maxLen) {
                return fallback("长度需为 " + minLen + "~" + maxLen + " 个字符");
            }
        } else if (minLen != null && length < minLen) {
            return fallback("长度不能少于 " + minLen + " 个字符");
        } else if (maxLen != null && length > maxLen) {
            return fallback("长度不能超过 " + maxLen + " 个字符");
        }

        switch (kind) {
            case NUMERIC:
                if (!isAsciiDigits(value)) {
                    return fallback("必须是纯数字");
                }
                break;
            case ALPHA:
                if (!isAsciiLetters(value)) {
                    return fallback("必须是纯字母");
                }
                break;
            case ALNUM:
                if (!isAsciiAlnum(value)) {
                    return fallback("必须是字母或数字");
                }
                break;
            case REGEX:
                if (pattern != null && !pattern.matcher(value).matches()) {
                    return fallback("格式不合法");
                }
                break;
            case ONE_OF:
                if (!candidates.isEmpty() && candidates.stream().noneMatch(value::equalsIgnoreCase)) {
                    return fallback("只能是 " + String.join("/", candidates));
                }
                break;
            default:
                break;
        }

        if (custom != null && !custom.test(value)) {
            return customReason != null ? customReason : fallback("未通过校验");
        }
        return null;
    }

    /** 内置校验的失败原因：显式覆盖优先，否则用各自默认文案。 */
    private String fallback(String defaultReason) {
        return failReason != null ? failReason : defaultReason;
    }

    /**
     * 纯数字按 ASCII 定义。
     * <p>
     * 不用 {@code StringUtils.isNumeric}：那一版走 {@code Character.isDigit}，全角"１２３"
     * 也算数字，会把用户打错的全角字符当成合法 id 放过去；负号又不接受，
     * 同一个方法里宽严不一致，排错时很难解释。
     */
    private static boolean isAsciiDigits(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiLetters(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiAlnum(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
                return false;
            }
        }
        return true;
    }

    /* ==================== 包内访问 ==================== */

    String label() {
        return label;
    }

    @Override
    public String toString() {
        return "ArgSpec{kind=" + kind
                + (minLen != null || maxLen != null ? ", len=" + minLen + "~" + maxLen : "")
                + (label != null ? ", label=" + label : "")
                + '}';
    }
}
