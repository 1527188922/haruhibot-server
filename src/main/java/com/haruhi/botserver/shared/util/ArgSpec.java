package com.haruhi.botserver.shared.util;

import java.util.ArrayList;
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
 * 类型校验可以有<b>多条</b>，按声明顺序逐条执行，全部通过才算通过：
 * <pre>{@code
 * ArgSpec.numeric()                          // 只要求纯数字
 * ArgSpec.numeric(1, 6)                      // 纯数字，且 1~6 个字符
 * ArgSpec.regex("[A-Za-z0-9]{8,25}")
 * ArgSpec.regex("[a-z]+").reason("只能是小写字母")
 * ArgSpec.oneOf("zip", "pdf")                // 候选值，忽略大小写
 * ArgSpec.numeric().label("页码").custom(v -> Integer.parseInt(v) <= 100, "不能超过 100 页")
 *
 * // 两条类型规则叠加：既要是纯字母，又要是候选值之一
 * ArgSpec.alpha().mustOneOf("reset", "status", "on", "off")
 * ArgSpec.oneOf("reset", "status").mustAlpha()          // 与上一行完全等价
 * }</pre>
 *
 * <h3>为什么实例方法都叫 {@code mustXxx}</h3>
 * 「追加一条规则」必须是<b>实例方法</b>，否则返回的是新对象，前面配好的长度、参数名、
 * 其它规则会全部丢掉——而 Java 允许经由实例调用静态方法，这种写法编译期不报错，
 * 只在运行时表现为"校验没生效"。
 * <p>
 * 但实例方法<b>不能</b>与同签名的静态工厂重名（{@code alpha()}、{@code oneOf(String...)}
 * 这类），所以追加方法统一用 {@code mustXxx} 前缀，静态工厂保留原名只用作链首：
 * <pre>{@code
 * ArgSpec.alpha().oneOf("reset", "status")     // ✗ oneOf 是静态工厂，alpha 被丢掉
 * ArgSpec.alpha().mustOneOf("reset", "status") // ✓ 两条规则都生效
 * }</pre>
 * 记住一句话：<b>静态工厂只能写在链首，链上其余都必须是实例方法。</b>
 * 需要合并一个已经建好的规格时用 {@link #and(ArgSpec)}。
 * <p>
 * 校验顺序固定为 长度 → 类型规则（按声明顺序）→ 自定义，先便宜后贵，
 * 失败时返回"最先发现的那条"原因，提示语最具体。
 *
 */
public final class ArgSpec {

    /** 校验类型。每一项都由本类内置实现，调用方只需要声明，不需要自己写判断。 */
    public enum Kind {
        /** 不校验。不进规则列表，等价于"没有这条规则"。 */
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

    /**
     * 一条类型规则。{@link Kind#ANY} 不会进列表——"不校验"就用空列表表示，
     * 这样 {@link #check(String)} 里不需要为它留一条什么都不做的分支。
     */
    private record Rule(Kind kind, Pattern pattern, List<String> candidates) {

        static Rule of(Kind kind) {
            return new Rule(kind, null, List.of());
        }

        @Override
        public String toString() {
            return switch (kind) {
                case REGEX -> "REGEX(" + (pattern == null ? "" : pattern.pattern()) + ")";
                case ONE_OF -> "ONE_OF(" + String.join("/", candidates) + ")";
                default -> kind.name();
            };
        }
    }

    private static final ArgSpec ANY = new ArgSpec(
            null, null, List.of(), null, null, null, null);

    /** 最少字符数（按 code point 计），null 表示不限。 */
    private final Integer minLen;

    /** 最多字符数（按 code point 计），null 表示不限。 */
    private final Integer maxLen;

    /** 类型规则，按声明顺序依次校验，全部通过才算通过；空列表表示不校验类型。 */
    private final List<Rule> rules;

    private final Predicate<String> custom;

    /** 自定义断言专属的失败原因，只在该断言失败时使用。 */
    private final String customReason;

    /** 参数名，用于生成"参数[页码=9a]"这样的提示；null 时提示语用"第 N 个参数"。 */
    private final String label;

    /** 覆盖内置校验的失败原因，null 时用默认文案。 */
    private final String failReason;

    private ArgSpec(Integer minLen, Integer maxLen, List<Rule> rules, Predicate<String> custom,
                    String customReason, String label, String failReason) {
        this.minLen = minLen;
        this.maxLen = maxLen;
        this.rules = rules == null ? List.of() : List.copyOf(rules);
        this.custom = custom;
        this.customReason = customReason;
        this.label = label;
        this.failReason = failReason;
    }

    private ArgSpec copy(Integer minLen, Integer maxLen, List<Rule> rules, Predicate<String> custom,
                         String customReason, String label, String failReason) {
        return new ArgSpec(minLen, maxLen, rules, custom, customReason, label, failReason);
    }

    private static ArgSpec of(Kind kind) {
        return new ArgSpec(null, null, List.of(Rule.of(kind)), null, null, null, null);
    }

    private static ArgSpec of(Rule rule) {
        return new ArgSpec(null, null, List.of(rule), null, null, null, null);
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
        return of(new Rule(Kind.REGEX, Pattern.compile(regex), List.of()));
    }

    /** 候选值之一，忽略大小写（命令别名本来就忽略大小写，参数沿用同一套直觉）。 */
    public static ArgSpec oneOf(String... values) {
        return of(new Rule(Kind.ONE_OF, null, candidates(values)));
    }

    /* ==================== 追加类型规则 ==================== */

    /** 追加"必须是纯数字"；已有同样规则时返回自身。 */
    public ArgSpec mustNumeric() {
        return withRule(Rule.of(Kind.NUMERIC));
    }

    /** 追加"必须是纯字母"；已有同样规则时返回自身。 */
    public ArgSpec mustAlpha() {
        return withRule(Rule.of(Kind.ALPHA));
    }

    /** 追加"必须是字母或数字"；已有同样规则时返回自身。 */
    public ArgSpec mustAlnum() {
        return withRule(Rule.of(Kind.ALNUM));
    }

    /**
     * 追加一条正则校验。多条正则会依次校验（交集），
     * 校验顺序即声明顺序，失败原因取最先失败的那条。
     */
    public ArgSpec mustRegex(String regex) {
        return withRule(new Rule(Kind.REGEX, Pattern.compile(regex), List.of()));
    }

    /**
     * 追加一条候选值校验。与已有的候选值规则取<b>交集</b>：
     * 两次 {@code mustOneOf} 意味着"必须同时在两个列表里"，几乎总是写错了。
     * 只想换一组候选值，请从静态工厂 {@link #oneOf(String...)} 重新开始。
     */
    public ArgSpec mustOneOf(String... values) {
        return withRule(new Rule(Kind.ONE_OF, null, candidates(values)));
    }

    /**
     * 把另一个规格里的<b>类型规则</b>追加进来，等价于逐个 {@code mustXxx}。
     * <p>
     * 只合并类型规则：长度、自定义断言、参数名、失败文案<b>不</b>合并，
     * 因为它们都是"单值"，合并时必然有一方被静默覆盖，不如让调用方明确写
     * {@link #len(int, int)} / {@link #custom(Predicate, String)} / {@link #label(String)}。
     * <p>
     * {@code other} 为 null 或 {@link #any()} 时返回自身。
     */
    public ArgSpec and(ArgSpec other) {
        if (other == null || other.rules.isEmpty()) {
            return this;
        }
        ArgSpec merged = this;
        for (Rule rule : other.rules) {
            merged = merged.withRule(rule);
        }
        return merged;
    }

    /**
     * 追加一条类型规则。
     * <p>
     * 完全重复的规则直接跳过：{@code alpha().mustAlpha()} 只校验一次。
     * 空候选值的 {@code oneOf} 也跳过——与历史语义一致（{@code oneOf()} 不带值等于不校验）。
     */
    private ArgSpec withRule(Rule rule) {
        if (rule == null || rule.kind() == Kind.ANY) {
            return this;
        }
        if (rule.kind() == Kind.ONE_OF && rule.candidates().isEmpty()) {
            return this;
        }
        if (containsRule(rule)) {
            return this;
        }
        List<Rule> merged = new ArrayList<>(rules.size() + 1);
        merged.addAll(rules);
        merged.add(rule);
        return copy(minLen, maxLen, merged, custom, customReason, label, failReason);
    }

    private boolean containsRule(Rule rule) {
        for (Rule exist : rules) {
            if (exist.kind() != rule.kind()) {
                continue;
            }
            if (exist.equals(rule)) {
                return true;
            }
            // Pattern 没有值语义的 equals，正则规则按 pattern 字符串比
            if (rule.kind() == Kind.REGEX && exist.pattern() != null && rule.pattern() != null
                    && exist.pattern().pattern().equals(rule.pattern().pattern())) {
                return true;
            }
        }
        return false;
    }

    private static List<String> candidates(String... values) {
        return values == null
                ? List.of()
                : Arrays.stream(values).filter(Objects::nonNull).map(String::strip).toList();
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
        return copy(minLen, maxLen, rules, predicate, reason, label, failReason);
    }

    /** 同时限制最小、最大字符数。 */
    public ArgSpec len(int minLen, int maxLen) {
        if (minLen < 0 || maxLen < 0) {
            throw new IllegalArgumentException("长度不能为负: " + minLen + "," + maxLen);
        }
        if (minLen > maxLen) {
            throw new IllegalArgumentException("最小长度不能大于最大长度: " + minLen + " > " + maxLen);
        }
        return copy(minLen, maxLen, rules, custom, customReason, label, failReason);
    }

    /** 只限制最小字符数。 */
    public ArgSpec minLen(int minLen) {
        return copy(minLen, maxLen, rules, custom, customReason, label, failReason);
    }

    /** 只限制最大字符数。 */
    public ArgSpec maxLen(int maxLen) {
        return copy(minLen, maxLen, rules, custom, customReason, label, failReason);
    }

    /**
     * 所有正则规则改为忽略大小写；没有正则规则时返回自身。
     * <p>
     * 只影响 {@link Kind#REGEX}：候选值本来就忽略大小写，纯字母/数字不受大小写影响。
     */
    public ArgSpec ignoreCase() {
        List<Rule> merged = new ArrayList<>(rules.size());
        boolean changed = false;
        for (Rule rule : rules) {
            if (rule.kind() == Kind.REGEX && rule.pattern() != null) {
                Pattern compiled = Pattern.compile(rule.pattern().pattern(),
                        rule.pattern().flags() | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                merged.add(new Rule(Kind.REGEX, compiled, rule.candidates()));
                changed = true;
            } else {
                merged.add(rule);
            }
        }
        return changed
                ? copy(minLen, maxLen, merged, custom, customReason, label, failReason)
                : this;
    }

    /** 给这一段起个名字，提示语会变成"参数[页码=9a]不合法：……"。 */
    public ArgSpec label(String label) {
        return copy(minLen, maxLen, rules, custom, customReason, label, failReason);
    }

    /**
     * 覆盖这一段<b>内置</b>校验的失败原因（长度、字符集、正则、候选值）。
     * <p>
     * 用于 {@code oneOf}、正则这类"默认文案说不清业务含义"的场景；
     * 只想改自定义断言的原因，用 {@link #custom(Predicate, String)} 的第二个参数。
     * <p>
     * 有<b>多条</b>类型规则时，这个原因会覆盖每一条的默认文案——
     * 此时文案必然说不具体，只适合"两条规则表达的是同一个业务约束"的情况。
     */
    public ArgSpec reason(String reason) {
        return copy(minLen, maxLen, rules, custom, customReason, label, reason);
    }

    /* ==================== 校验 ==================== */

    /**
     * 是否"什么都不校验"。
     * <p>
     * 没有长度、没有类型规则、没有自定义断言就是 any；{@link CommandUtil} 会跳过这类规则，
     * 省掉一次方法调用和若干次字符串比较。
     */
    public boolean isAny() {
        return rules.isEmpty() && minLen == null && maxLen == null && custom == null;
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

        for (Rule rule : rules) {
            String reason = checkRule(rule, value);
            if (reason != null) {
                return fallback(reason);
            }
        }

        if (custom != null && !custom.test(value)) {
            return customReason != null ? customReason : fallback("未通过校验");
        }
        return null;
    }

    /**
     * 单条类型规则的校验。
     * <p>
     * 按声明顺序执行意味着"最先失败的那条"决定提示语：先 {@code alpha()} 再
     * {@code mustOneOf(...)} 时，输错候选值得到的是"只能是 a/b/c"，而不是"必须是纯字母"，
     * 这对用户更有用；反过来写在前面就先报字符集。
     */
    private String checkRule(Rule rule, String value) {
        return switch (rule.kind()) {
            case NUMERIC -> isAsciiDigits(value) ? null : "必须是纯数字";
            case ALPHA -> isAsciiLetters(value) ? null : "必须是纯字母";
            case ALNUM -> isAsciiAlnum(value) ? null : "必须是字母或数字";
            case REGEX -> rule.pattern() == null || rule.pattern().matcher(value).matches()
                    ? null : "格式不合法";
            case ONE_OF -> rule.candidates().isEmpty()
                    || rule.candidates().stream().anyMatch(value::equalsIgnoreCase)
                    ? null : "只能是 " + String.join("/", rule.candidates());
            default -> null;
        };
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
        return "ArgSpec{rules=" + rules
                + (minLen != null || maxLen != null ? ", len=" + minLen + "~" + maxLen : "")
                + (label != null ? ", label=" + label : "")
                + '}';
    }
}
