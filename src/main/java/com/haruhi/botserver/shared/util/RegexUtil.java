package com.haruhi.botserver.shared.util;

import lombok.extern.slf4j.Slf4j;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 指令 / 文本正则匹配工具。
 * <p>
 * 解决的问题：handler 里到处都是"先判断命令、再抠参数"的重复代码，
 * 而抠参数普遍靠 {@code replaceFirst(cmd, "")} 或 {@code substring(indexOf("答") + 1)}
 * 猜字符位置，容易算错；同时 {@code String.matches()} 每次调用都重新编译正则。
 * <p>
 * 本类只处理 {@link String}，不依赖 {@code Message}，保持 {@code shared} 包不引入上层依赖。
 * 取 {@code rawMessage} 还是 {@code getText(-1)} 由调用方决定。
 * <p>
 * 三层 API：
 * <ol>
 *     <li>只要布尔值：{@link #matches} / {@link #contains} / {@link #matchesAny} / {@link #startsWithAny}</li>
 *     <li>要参数：{@link #match} / {@link #findAll}</li>
 *     <li>指令式（别名前缀 + 剩余参数）：{@link #command}</li>
 * </ol>
 *
 * <h3>典型用法</h3>
 * <pre>{@code
 * MatchResult<RegexMatch> result = RegexUtil.match(regex, text);
 * if (!result.isMatched()) {
 *     return false;
 * }
 * RegexMatch m = result.getData();
 * String uid = m.group(1);
 * Integer page = m.intGroup(2);
 * String rest = m.rest();
 * }</pre>
 *
 * <h3>命令匹配的两个默认行为</h3>
 * <ul>
 *     <li><b>不区分大小写</b>：{@code PIX} / {@code pix} / {@code PiX} 等价，
 *         所以别名列表里不需要再手写大小写两版。</li>
 *     <li><b>命令与首个参数之间的空格可有可无</b>：{@code 点歌 晴天} 与
 *         {@code 点歌晴天} 等价，且兼容 U+3000 全角空格。</li>
 * </ul>
 * 代价是命令后不加词边界，{@code pixr} 会被 {@code command("pix")} 命中并得到
 * {@code rest() = "r"}。需要边界时显式传 {@link RegexFlag#WORD_BOUNDARY}。
 *
 * @see RegexMatch
 * @see RegexFlag
 * @see MatchResult
 */
@Slf4j
public final class RegexUtil {

    private RegexUtil() {
    }

    /** Pattern 缓存上限。正则集合是静态的，正常使用远不会触及。 */
    private static final int MAX_CACHE = 512;

    private static final Map<String, Compiled> CACHE = new ConcurrentHashMap<>();

    /** 命令与首个参数之间的可选空白，含 U+3000 全角空格。 */
    private static final String COMMAND_SEPARATOR = "[\\s\\u3000]*";

    /** 词边界断言：只排斥紧随的 ASCII 字母，汉字和数字放行。 */
    private static final String WORD_BOUNDARY_ASSERT = "(?![a-zA-Z])";

    /** 命令别名里不该出现的正则元字符，出现即说明大概率误用了 command()。 */
    private static final String META_CHARACTERS = "([\\^$*+?{";

    private static final RegexFlag[] NO_FLAGS = new RegexFlag[0];

    /* ==================================================================
     * 1. 只要布尔值
     * ================================================================== */

    /**
     * 整串匹配，等价于 {@link String#matches(String)}，但走 Pattern 缓存。
     * <p>
     * 这是无参数命令的正确用法：{@code 状态好不好} 不应该命中 {@code 状态}。
     *
     * @param regex 正则
     * @param text  待匹配文本，null 时返回 false
     * @param flags 可选标志，如 {@link RegexFlag#IGNORE_CASE}、{@link RegexFlag#TRIM}
     * @return 是否整串匹配
     * @throws IllegalArgumentException 正则非法
     */
    public static boolean matches(String regex, String text, RegexFlag... flags) {
        String prepared = prepare(text, flags);
        if (prepared == null || isBlankUnmatched(prepared, flags)) {
            return false;
        }
        return compile(regex, toPatternFlags(flags)).pattern().matcher(prepared).matches();
    }

    /**
     * 子串命中，等价于 {@code matcher.find()}。
     *
     * @param regex 正则
     * @param text  待匹配文本，null 时返回 false
     * @param flags 可选标志
     * @return 文本中是否存在匹配
     * @throws IllegalArgumentException 正则非法
     */
    public static boolean contains(String regex, String text, RegexFlag... flags) {
        String prepared = prepare(text, flags);
        if (prepared == null || isBlankUnmatched(prepared, flags)) {
            return false;
        }
        return compile(regex, toPatternFlags(flags)).pattern().matcher(prepared).find();
    }

    /**
     * 别名列表中任意一个与文本<b>完全相等</b>即命中。
     * <p>
     * 固定不区分大小写。用于 {@code 所有功能|显示所有功能} 这类无参数命令。
     *
     * @param aliases 别名列表，用 {@code |} 分隔，例如 {@code "所有功能|显示所有功能"}
     * @param text    待匹配文本
     * @return 是否命中
     */
    public static boolean matchesAny(String aliases, String text) {
        if (text == null) {
            return false;
        }
        List<String> cleaned = splitAliases(aliases);
        if (cleaned.isEmpty()) {
            return false;
        }
        return compile(buildAliasRegex(cleaned), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .pattern().matcher(text).matches();
    }

    /**
     * 别名列表中任意一个是文本的前缀即命中。
     * <p>
     * 固定不区分大小写，但不消费命令后的空白——需要消费空白和拿剩余参数请用
     * {@link #command(String, String, RegexFlag...)}。
     *
     * @param aliases 别名列表，用 {@code |} 分隔
     * @param text    待匹配文本
     * @return 是否命中
     */
    public static boolean startsWithAny(String aliases, String text) {
        if (text == null) {
            return false;
        }
        List<String> cleaned = splitAliases(aliases);
        if (cleaned.isEmpty()) {
            return false;
        }
        return compile(buildAliasRegex(cleaned), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .pattern().matcher(text).lookingAt();
    }

    /* ==================================================================
     * 2. 要参数
     * ================================================================== */

    /**
     * 整串匹配并返回参数。
     *
     * @param regex 正则
     * @param text  待匹配文本
     * @return 命中时 {@code data} 为 {@link RegexMatch}，否则 {@link MatchResult#unmatched()}
     * @throws IllegalArgumentException 正则非法
     */
    public static MatchResult<RegexMatch> match(String regex, String text) {
        return match(regex, text, NO_FLAGS);
    }

    /**
     * 按指定选项匹配并返回参数。
     * <p>
     * 默认整串匹配，要子串匹配传 {@link RegexFlag#FIND}。
     *
     * @param regex 正则
     * @param text  待匹配文本
     * @param flags 可选标志
     * @return 命中时 {@code data} 为 {@link RegexMatch}，否则 {@link MatchResult#unmatched()}
     * @throws IllegalArgumentException 正则非法（{@link java.util.regex.PatternSyntaxException} 是它的子类）
     */
    public static MatchResult<RegexMatch> match(String regex, String text, RegexFlag... flags) {
        String prepared = prepare(text, flags);
        if (prepared == null || isBlankUnmatched(prepared, flags)) {
            return MatchResult.unmatched();
        }
        Compiled compiled = compile(regex, toPatternFlags(flags));
        Matcher matcher = compiled.pattern().matcher(prepared);
        boolean found = hasFlag(flags, RegexFlag.FIND) ? matcher.find() : matcher.matches();
        if (!found) {
            return MatchResult.unmatched();
        }
        return MatchResult.matched(build(matcher, text, prepared, compiled.namedGroups()));
    }

    /**
     * 与 {@link #match(String, String, RegexFlag...)} 相同，但正则非法时降级为"未命中"并记 error 日志。
     * <p>
     * 给<b>配置驱动</b>的正则用（自定义回复等），避免一条脏数据让整个 handler 失效。
     * 硬编码在 {@code RegexEnum} 里的正则应该用 {@link #match} 快速失败，在开发期就炸出来。
     */
    public static MatchResult<RegexMatch> matchLenient(String regex, String text, RegexFlag... flags) {
        try {
            return match(regex, text, flags);
        } catch (RuntimeException e) {
            // 配置驱动的正则可能每条消息都失败，只打消息不打堆栈，避免日志被刷爆
            log.error("正则匹配失败，已按未命中处理，regex={}，原因：{}", regex, e.getMessage());
            return MatchResult.unmatched();
        }
    }

    /**
     * 找出文本中所有匹配项。
     * <p>
     * 用于从自由文本里抽取 URL、磁力链接、BV 号等。
     *
     * @param regex 正则
     * @param text  待扫描文本
     * @param flags 可选标志（{@code FIND} 恒生效，无需传）
     * @return 匹配列表，无命中时返回空列表
     * @throws IllegalArgumentException 正则非法
     */
    public static List<RegexMatch> findAll(String regex, String text, RegexFlag... flags) {
        String prepared = prepare(text, flags);
        if (prepared == null || prepared.isEmpty()) {
            return List.of();
        }
        Compiled compiled = compile(regex, toPatternFlags(flags));
        Matcher matcher = compiled.pattern().matcher(prepared);
        List<RegexMatch> result = new ArrayList<>();
        while (matcher.find()) {
            result.add(build(matcher, text, prepared, compiled.namedGroups()));
        }
        return result;
    }

    /* ==================================================================
     * 3. 指令式：别名前缀 + 剩余参数
     * ================================================================== */

    /**
     * 按命令别名匹配，并把命令之后的剩余文本作为参数返回。
     *
     * @param aliases 纯文本别名列表，用 {@code |} 分隔，例如 {@code "点歌|点歌台"}
     * @param text    待匹配文本
     * @return 命中时 {@code data.rest()} 为命令之后的参数
     */
    public static MatchResult<RegexMatch> command(String aliases, String text) {
        return command(aliases, text, NO_FLAGS);
    }

    /**
     * 按命令别名匹配，并把命令之后的剩余文本作为参数返回。
     * <p>
     * 对别名固定做四件事：
     * <ol>
     *     <li>按 {@code |} 拆分并逐项 {@link String#strip()}——{@code "点歌 "} 与 {@code "点歌"} 等价</li>
     *     <li>按长度降序排列——保证最长别名优先命中，因为 Java 的交替是"最左优先"而非"最长优先"</li>
     *     <li>逐项 {@link Pattern#quote(String)}——别名里的 {@code .} {@code (} 按字面量处理</li>
     *     <li>拼成 {@code ^(?:别名1|别名2)[\s\u3000]*}——命令与首个参数之间的空白可有可无</li>
     * </ol>
     * 大小写固定不敏感。
     * <p>
     * <b>只接受纯别名列表</b>，不能传含正则元字符的表达式。像
     * {@code (?i)^(?:b站订阅|订阅b站直播)\s*(\d+)$} 这种拆分会破坏语义，必须用
     * {@link #match(String, String, RegexFlag...)}。
     *
     * @param aliases 纯文本别名列表
     * @param text    待匹配文本
     * @param flags   可选标志，支持 {@link RegexFlag#WORD_BOUNDARY}、{@link RegexFlag#TRIM}、
     *                {@link RegexFlag#NORMALIZE}、{@link RegexFlag#BLANK_UNMATCHED}
     * @return 命中时 {@code data.rest()} 为命令之后的参数
     * @throws IllegalArgumentException 别名为空，或传了 {@link RegexFlag#LITERAL}
     */
    public static MatchResult<RegexMatch> command(String aliases, String text, RegexFlag... flags) {
        if (hasFlag(flags, RegexFlag.LITERAL)) {
            throw new IllegalArgumentException("command() 不支持 LITERAL，别名内部已做 Pattern.quote，请改用 match()");
        }
        String prepared = prepare(text, flags);
        if (prepared == null || isBlankUnmatched(prepared, flags)) {
            return MatchResult.unmatched();
        }
        Compiled compiled = commandPattern(aliases, hasFlag(flags, RegexFlag.WORD_BOUNDARY));
        Matcher matcher = compiled.pattern().matcher(prepared);
        if (!matcher.find()) {
            return MatchResult.unmatched();
        }
        return MatchResult.matched(build(matcher, text, prepared, compiled.namedGroups()));
    }

    /* ==================================================================
     * 内部实现
     * ================================================================== */

    /** 编译结果：Pattern 与命名组映射一起缓存，命名组只在首次编译时解析一次。 */
    private record Compiled(Pattern pattern, Map<String, Integer> namedGroups) {
    }

    private static Compiled compile(String regex, int flags) {
        if (regex == null || regex.isBlank()) {
            throw new IllegalArgumentException("正则不能为空");
        }
        String key = flags + "\u0001" + regex;
        Compiled cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        if (CACHE.size() >= MAX_CACHE) {
            CACHE.clear();
            log.warn("RegexUtil 缓存达到上限 {} 已清空，请检查是否有动态拼接正则", MAX_CACHE);
        }
        return CACHE.computeIfAbsent(key, k ->
                new Compiled(Pattern.compile(regex, flags), parseNamedGroups(regex)));
    }

    private static Compiled commandPattern(String aliases, boolean wordBoundary) {
        String regex = buildCommandRegex(aliases, wordBoundary);
        return compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static String buildCommandRegex(String aliases, boolean wordBoundary) {
        List<String> cleaned = splitAliases(aliases);
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("命令别名不能为空：" + aliases);
        }
        // Java 的交替是最左优先而非最长优先，必须让长别名排在前面
        cleaned.sort(Comparator.comparingInt(String::length).reversed());
        StringBuilder sb = new StringBuilder("^(?:");
        for (int i = 0; i < cleaned.size(); i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(Pattern.quote(cleaned.get(i)));
        }
        sb.append(')').append(COMMAND_SEPARATOR);
        if (wordBoundary) {
            sb.append(WORD_BOUNDARY_ASSERT);
        }
        return sb.toString();
    }

    private static String buildAliasRegex(List<String> aliases) {
        StringBuilder sb = new StringBuilder("(?:");
        for (int i = 0; i < aliases.size(); i++) {
            if (i > 0) {
                sb.append('|');
            }
            sb.append(Pattern.quote(aliases.get(i)));
        }
        return sb.append(')').toString();
    }

    private static List<String> splitAliases(String aliases) {
        if (aliases == null || aliases.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String part : aliases.split("\\|", -1)) {
            String trimmed = part.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (containsMetaCharacter(trimmed)) {
                log.warn("command() 别名疑似含正则元字符：[{}]，可能是误用，请改用 RegexUtil.match()", trimmed);
            }
            result.add(trimmed);
        }
        return result;
    }

    private static boolean containsMetaCharacter(String alias) {
        for (int i = 0; i < alias.length(); i++) {
            if (META_CHARACTERS.indexOf(alias.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析命名捕获组，得到 名称 -> 捕获组下标 的映射。
     * <p>
     * JDK 没有公开 API 能拿到命名组下标，只能扫一遍正则源码。需要正确跳过：
     * 转义字符、字符类内部（{@code [...]} 里的 {@code (} 不是分组）、
     * 以及 {@code (?:} {@code (?=} {@code (?!} {@code (?<=} {@code (?<!} {@code (?>}
     * {@code (?i)} 这些非捕获结构。
     */
    static Map<String, Integer> parseNamedGroups(String regex) {
        Map<String, Integer> named = new LinkedHashMap<>();
        int groupIndex = 0;
        boolean inCharacterClass = false;
        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (inCharacterClass) {
                if (c == ']') {
                    inCharacterClass = false;
                }
                continue;
            }
            if (c == '[') {
                inCharacterClass = true;
                continue;
            }
            if (c != '(') {
                continue;
            }
            boolean nonCapturing = i + 1 < regex.length() && regex.charAt(i + 1) == '?';
            if (!nonCapturing) {
                groupIndex++;
                continue;
            }
            // (?<name> 是命名捕获组；(?<= (?<! 是后向断言，其余 (?... 都不是捕获组
            boolean namedStart = i + 2 < regex.length() && regex.charAt(i + 2) == '<'
                    && i + 3 < regex.length()
                    && regex.charAt(i + 3) != '='
                    && regex.charAt(i + 3) != '!';
            if (namedStart) {
                int close = regex.indexOf('>', i + 3);
                if (close > i + 3) {
                    groupIndex++;
                    named.put(regex.substring(i + 3, close), groupIndex);
                    i = close;
                }
            }
        }
        return Collections.unmodifiableMap(named);
    }

    private static RegexMatch build(Matcher matcher, String original, String input,
                                    Map<String, Integer> namedGroups) {
        int count = matcher.groupCount();
        List<String> groups = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            groups.add(matcher.group(i));
        }
        return new RegexMatch(original, input, matcher.group(), matcher.start(), matcher.end(),
                Collections.unmodifiableList(groups), namedGroups);
    }

    private static String prepare(String text, RegexFlag[] flags) {
        if (text == null) {
            return null;
        }
        String result = text;
        if (hasFlag(flags, RegexFlag.NORMALIZE)) {
            result = Normalizer.normalize(result, Normalizer.Form.NFKC);
        }
        if (hasFlag(flags, RegexFlag.TRIM)) {
            result = result.strip();
        }
        return result;
    }

    private static boolean isBlankUnmatched(String prepared, RegexFlag[] flags) {
        return hasFlag(flags, RegexFlag.BLANK_UNMATCHED) && prepared.isBlank();
    }

    private static int toPatternFlags(RegexFlag[] flags) {
        int result = 0;
        if (flags == null) {
            return result;
        }
        for (RegexFlag flag : flags) {
            if (flag == null) {
                continue;
            }
            switch (flag) {
                case IGNORE_CASE -> result |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
                case DOT_ALL -> result |= Pattern.DOTALL;
                case MULTILINE -> result |= Pattern.MULTILINE;
                case LITERAL -> result |= Pattern.LITERAL;
                default -> {
                    // FIND / TRIM / NORMALIZE / BLANK_UNMATCHED / WORD_BOUNDARY 在调用侧处理
                }
            }
        }
        return result;
    }

    private static boolean hasFlag(RegexFlag[] flags, RegexFlag target) {
        if (flags == null) {
            return false;
        }
        for (RegexFlag flag : flags) {
            if (flag == target) {
                return true;
            }
        }
        return false;
    }

    /**
     * 当前 Pattern 缓存条目数，仅供自检与诊断使用。
     */
    static int cacheSize() {
        return CACHE.size();
    }

    /* ==================================================================
     * 自检入口：覆盖全部 API 与边界行为，直接 run 即可
     * ================================================================== */

    /** 自检用的枚举，验证 enumGroup 的 name / toString 匹配。 */
    private enum DemoUnit {
        DAY, HOUR
    }

//    public static void main(String[] args) {
//        Demo demo = new Demo();
//
//        System.out.println("════════════════════════════════════════════════════════════");
//        System.out.println(" RegexUtil 自检：覆盖全部 API 与边界行为");
//        System.out.println(" 每个用例断言失败会标记 [FAIL]，末尾汇总");
//        System.out.println("════════════════════════════════════════════════════════════");
//
//        /* ---------------- 1 ---------------- */
//        demo.section("1. matches：整串匹配，只要布尔值");
//        demo.ok("matches(\"\\\\d+\", \"123\")", RegexUtil.matches("\\d+", "123"), true);
//        demo.ok("matches(\"\\\\d+\", \"a123\")  整串不匹配", RegexUtil.matches("\\d+", "a123"), false);
//        demo.ok("matches(\"\\\\d+\", null)      null 安全", RegexUtil.matches("\\d+", null), false);
//        demo.ok("matches(\"\\\\d+\", \"  123  \", TRIM)", RegexUtil.matches("\\d+", "  123  ", RegexFlag.TRIM), true);
//        demo.ok("matches(\"[a-z]+\", \"ABC\")  默认区分大小写", RegexUtil.matches("[a-z]+", "ABC"), false);
//        demo.ok("matches(\"[a-z]+\", \"ABC\", IGNORE_CASE)", RegexUtil.matches("[a-z]+", "ABC", RegexFlag.IGNORE_CASE), true);
//
//        /* ---------------- 2 ---------------- */
//        demo.section("2. contains：子串命中");
//        demo.ok("contains(\"\\\\d+\", \"a123b\")", RegexUtil.contains("\\d+", "a123b"), true);
//        demo.ok("contains(\"xyz\", \"a123b\")", RegexUtil.contains("xyz", "a123b"), false);
//        demo.ok("contains(\"状态\", \"状态好不好\")", RegexUtil.contains("状态", "状态好不好"), true);
//
//        /* ---------------- 3 ---------------- */
//        demo.section("3. matchesAny / startsWithAny：别名列表，固定不区分大小写");
//        demo.ok("matchesAny(\"所有功能|显示所有功能\", \"显示所有功能\")",
//                RegexUtil.matchesAny("所有功能|显示所有功能", "显示所有功能"), true);
//        demo.ok("matchesAny(\"所有功能|显示所有功能\", \"显示所有功能吧\")  必须完全相等",
//                RegexUtil.matchesAny("所有功能|显示所有功能", "显示所有功能吧"), false);
//        demo.ok("matchesAny(\"pix\", \"PIX\")  大小写不敏感",
//                RegexUtil.matchesAny("pix", "PIX"), true);
//        demo.ok("startsWithAny(\"pix|pixr\", \"pixr白丝\")",
//                RegexUtil.startsWithAny("pix|pixr", "pixr白丝"), true);
//        demo.ok("startsWithAny(\"pix\", \"唱歌\")",
//                RegexUtil.startsWithAny("pix", "唱歌"), false);
//
//        /* ---------------- 4 ---------------- */
//        demo.section("4. match：捕获组");
//        MatchResult<RegexMatch> r4 = RegexUtil.match("(\\d+)-(\\d+)", "2026-12");
//        demo.ok("match(\"(\\\\d+)-(\\\\d+)\", \"2026-12\") 命中", r4.isMatched(), true);
//        demo.eq("  group(1)", r4.getData().group(1), "2026");
//        demo.eq("  group(2)", r4.getData().group(2), "12");
//        demo.eq("  group(0) 等价 value()", r4.getData().group(0), "2026-12");
//        demo.eq("  group(9) 越界返回 null", r4.getData().group(9), null);
//        demo.eq("  group(9, \"默认值\")", r4.getData().group(9, "默认值"), "默认值");
//        demo.ok("  hasGroup(1)", r4.getData().hasGroup(1), true);
//        demo.ok("  hasGroup(9)", r4.getData().hasGroup(9), false);
//        demo.eq("  groupCount()", r4.getData().groupCount(), 2);
//
//        MatchResult<RegexMatch> r4b = RegexUtil.match("(a)?(b)", "b");
//        demo.eq("可选组未参与匹配时 group(1)", r4b.getData().group(1), null);
//        demo.eq("可选组未参与匹配时 group(2)", r4b.getData().group(2), "b");
//
//        /* ---------------- 5 ---------------- */
//        demo.section("5. match + FIND：子串匹配");
//        demo.ok("match(\"\\\\d+\", \"a123\") 默认整串 -> 不命中",
//                RegexUtil.match("\\d+", "a123").isMatched(), false);
//        MatchResult<RegexMatch> r5 = RegexUtil.match("\\d+", "a123b", RegexFlag.FIND);
//        demo.ok("match(\"\\\\d+\", \"a123b\", FIND) 命中", r5.isMatched(), true);
//        demo.eq("  value()", r5.getData().value(), "123");
//        demo.eq("  before()", r5.getData().before(), "a");
//        demo.eq("  rest()", r5.getData().rest(), "b");
//
//        /* ---------------- 6 ---------------- */
//        demo.section("6. 命名捕获组");
//        MatchResult<RegexMatch> r6 = RegexUtil.match("(?<year>\\d{4})-(?<month>\\d{2})", "2026-12");
//        demo.eq("group(\"year\")", r6.getData().group("year"), "2026");
//        demo.eq("group(\"month\")", r6.getData().group("month"), "12");
//        demo.eq("group(\"nope\") 不存在返回 null", r6.getData().group("nope"), null);
//        demo.eq("group(1) 与命名组等价", r6.getData().group(1), "2026");
//
//        MatchResult<RegexMatch> r6b = RegexUtil.match("(?:前缀)(?<num>\\d+)(?=后)", "前缀42后", RegexFlag.FIND);
//        demo.eq("非捕获组不占下标，命名组仍是 1", r6b.getData().group("num"), "42");
//        demo.eq("  groupCount() 只数捕获组", r6b.getData().groupCount(), 1);
//
//        /* ---------------- 7 ---------------- */
//        demo.section("7. rest / before / restTrimmed / hasRest：取代 replaceFirst 与 substring(indexOf)");
//        MatchResult<RegexMatch> r7 = RegexUtil.match("添加词条(.*?)答", "添加词条你好答世界", RegexFlag.FIND);
//        demo.eq("添加词条(.*?)答 的 group(1)", r7.getData().group(1), "你好");
//        demo.eq("  同一行的 rest() 就是答案，不需要 indexOf(\"答\")", r7.getData().rest(), "世界");
//
//        MatchResult<RegexMatch> r7b = RegexUtil.match("(.*?)答", "答答案", RegexFlag.FIND);
//        demo.eq("关键词本身含\"答\"时 rest() 仍然正确", r7b.getData().rest(), "答案");
//        demo.eq("  group(1) 为空串", r7b.getData().group(1), "");
//
//        MatchResult<RegexMatch> r7c = RegexUtil.match("abc", "abc   ", RegexFlag.FIND);
//        demo.eq("rest() 保留尾随空白", r7c.getData().rest(), "   ");
//        demo.eq("restTrimmed() 去掉尾随空白", r7c.getData().restTrimmed(), "");
//        demo.ok("hasRest() 判断是否有参数", r7c.getData().hasRest(), false);
//
//        /* ---------------- 8 ---------------- */
//        demo.section("8. restSplit：多参数按分隔符切分");
//        MatchResult<RegexMatch> r8 = RegexUtil.command("pixr", "pixr 白丝,黑丝");
//        demo.eq("pixr 白丝,黑丝 -> rest()", r8.getData().rest(), "白丝,黑丝");
//        demo.eq("  restSplit(\"[,，]\")", r8.getData().restSplit("[,，]"), List.of("白丝", "黑丝"));
//        demo.eq("全角逗号同样切分", RegexUtil.command("pixr", "pixr白丝，黑丝").getData().restSplit("[,，]"),
//                List.of("白丝", "黑丝"));
//        demo.eq("空参数返回空列表而非 [\"\"]", RegexUtil.command("pixr", "pixr").getData().restSplit("[,，]"),
//                List.of());
//
//        /* ---------------- 9 ---------------- */
//        demo.section("9. intGroup / longGroup / enumGroup：捕获组类型化");
//        MatchResult<RegexMatch> r9 = RegexUtil.match("聊天记录(\\d+)天", "聊天记录3天");
//        demo.ok("聊天记录(\\\\d+)天 命中", r9.isMatched(), true);
//        demo.eq("  intGroup(1)", r9.getData().intGroup(1), 3);
//        demo.ok("  参数非数字时整条不命中（正则层面就挡住了）",
//                RegexUtil.match("聊天记录(\\d+)天", "聊天记录abc天").isMatched(), false);
//        demo.eq("  捕获到了但转不成数字返回 null",
//                RegexUtil.match("(\\w+)", "abc").getData().intGroup(1), null);
//        demo.eq("  溢出返回 null", RegexUtil.match("(\\d+)", "999999999999").getData().intGroup(1), null);
//        demo.eq("  负数正常解析", RegexUtil.match("(-?\\d+)", "-5").getData().intGroup(1), -5);
//        demo.eq("  前导空格自动 strip", RegexUtil.match("(\\s*\\d+)", "  42").getData().intGroup(1), 42);
//        demo.eq("  intGroup 取不到用默认值", RegexUtil.match("(a)", "a").getData().intGroup(1, -1), -1);
//
//        demo.eq("longGroup 处理大数",
//                RegexUtil.match("(\\d+)", "1234567890123").getData().longGroup(1), 1234567890123L);
//        demo.eq("  longGroup 非数字返回 null",
//                RegexUtil.match("(\\w+)", "abc").getData().longGroup(1), null);
//
//        demo.eq("enumGroup 按 name 匹配",
//                RegexUtil.match("(\\w+)", "DAY").getData().enumGroup(1, DemoUnit.class), DemoUnit.DAY);
//        demo.eq("enumGroup 忽略大小写",
//                RegexUtil.match("(\\w+)", "hour").getData().enumGroup(1, DemoUnit.class), DemoUnit.HOUR);
//        demo.eq("enumGroup 匹配不到返回 null",
//                RegexUtil.match("(\\w+)", "WEEK").getData().enumGroup(1, DemoUnit.class), null);
//
//        demo.section("9.1 intRest / longRest：命令后整段就是参数");
//        demo.eq("command(\"jm\", \"jm123456\") -> intRest()",
//                RegexUtil.command("jm", "jm123456").getData().intRest(), 123456);
//        demo.eq("  longRest()", RegexUtil.command("jm", "jm123456").getData().longRest(), 123456L);
//        demo.eq("  空参数返回 null", RegexUtil.command("jm", "jm").getData().intRest(), null);
//        demo.eq("  非数字返回 null", RegexUtil.command("jm", "jmabc").getData().intRest(), null);
//        demo.eq("  command 的 group(1) 恒为 null（别名是非捕获组）",
//                RegexUtil.command("jm", "jm123456").getData().group(1), null);
//
//        /* ---------------- 10 ---------------- */
//        demo.section("10. command：大小写不敏感");
//        demo.eq("command(\"pix\", \"pix 白丝\")", RegexUtil.command("pix", "pix 白丝").getData().rest(), "白丝");
//        demo.eq("command(\"pix\", \"PIX 白丝\")", RegexUtil.command("pix", "PIX 白丝").getData().rest(), "白丝");
//        demo.eq("command(\"pix\", \"PiX白丝\")", RegexUtil.command("pix", "PiX白丝").getData().rest(), "白丝");
//        demo.eq("command(\"pix统计\", \"PIX统计\")",
//                RegexUtil.command("pix统计", "PIX统计").getData().rest(), "");
//
//        /* ---------------- 11 ---------------- */
//        demo.section("11. command：命令与首个参数之间的空格可有可无");
//        demo.eq("点歌 晴天（半角空格）", RegexUtil.command("点歌", "点歌 晴天").getData().rest(), "晴天");
//        demo.eq("点歌晴天（无空格）", RegexUtil.command("点歌", "点歌晴天").getData().rest(), "晴天");
//        demo.eq("点歌\\u3000晴天（全角空格）", RegexUtil.command("点歌", "点歌\u3000晴天").getData().rest(), "晴天");
//        demo.eq("点歌 后跟三个空格", RegexUtil.command("点歌", "点歌   ").getData().rest(), "");
//        demo.ok("命令单独出现也命中", RegexUtil.command("点歌", "点歌").isMatched(), true);
//        demo.ok("唱歌 晴天 不命中", RegexUtil.command("点歌", "唱歌 晴天").isMatched(), false);
//        demo.eq("别名自带尾空格也能匹配无空格输入",
//                RegexUtil.command("点歌 ", "点歌晴天").getData().rest(), "晴天");
//
//        /* ---------------- 12 ---------------- */
//        demo.section("12. command：最长别名优先（Java 交替是最左优先，不是最长优先）");
//        demo.eq("command(\"pix|pixr\", \"pixr白丝\") -> 必须得到 白丝",
//                RegexUtil.command("pix|pixr", "pixr白丝").getData().rest(), "白丝");
//        demo.eq("command(\"pix|pixr\", \"pix白丝\")",
//                RegexUtil.command("pix|pixr", "pix白丝").getData().rest(), "白丝");
//        demo.eq("command(\"点歌|点歌台\", \"点歌台晴天\")",
//                RegexUtil.command("点歌|点歌台", "点歌台晴天").getData().rest(), "晴天");
//
//        /* ---------------- 13 ---------------- */
//        demo.section("13. command：别名清洗与空别名");
//        demo.ok("别名列表里的空项被过滤（a||b 命中 b）",
//                RegexUtil.command("a||b", "b").isMatched(), true);
//        demo.eq("  且 rest() 为空", RegexUtil.command("a||b", "b").getData().rest(), "");
//        demo.throwsIae("别名全为空白时抛 IllegalArgumentException",
//                () -> RegexUtil.command("   ", "x"));
//        demo.throwsIae("command 传 LITERAL 抛 IllegalArgumentException",
//                () -> RegexUtil.command("pix", "pix", RegexFlag.LITERAL));
//
//        /* ---------------- 14 ---------------- */
//        demo.section("14. WORD_BOUNDARY：处理互为 ASCII 前缀的命令组");
//        demo.eq("默认：command(\"pix\", \"pixr白丝\") 被截成 r白丝",
//                RegexUtil.command("pix", "pixr白丝").getData().rest(), "r白丝");
//        demo.ok("加 WORD_BOUNDARY：pix 不再命中 pixr",
//                RegexUtil.command("pix", "pixr白丝", RegexFlag.WORD_BOUNDARY).isMatched(), false);
//        demo.eq("加 WORD_BOUNDARY：仍命中 pix白丝（汉字放行）",
//                RegexUtil.command("pix", "pix白丝", RegexFlag.WORD_BOUNDARY).getData().rest(), "白丝");
//        demo.eq("加 WORD_BOUNDARY：仍命中 pix123（数字放行）",
//                RegexUtil.command("pix", "pix123", RegexFlag.WORD_BOUNDARY).getData().rest(), "123");
//        demo.ok("加 WORD_BOUNDARY：pix 单独出现仍命中",
//                RegexUtil.command("pix", "pix", RegexFlag.WORD_BOUNDARY).isMatched(), true);
//
//        /* ---------------- 15 ---------------- */
//        demo.section("15. NORMALIZE：NFKC 归一化全角标点 / 空格 / 字母数字");
//        demo.ok("不开 NORMALIZE：jm１２３ 不匹配 jm(\\\\d+)",
//                RegexUtil.match("jm(\\d+)", "jm\uFF11\uFF12\uFF13").isMatched(), false);
//        demo.eq("开 NORMALIZE：jm１２３ -> group(1) 为半角 123",
//                RegexUtil.match("jm(\\d+)", "jm\uFF11\uFF12\uFF13", RegexFlag.NORMALIZE).getData().group(1), "123");
//        demo.eq("original() 仍返回原始全角输入",
//                RegexUtil.match("jm(\\d+)", "jm\uFF11\uFF12\uFF13", RegexFlag.NORMALIZE).getData().original(),
//                "jm\uFF11\uFF12\uFF13");
//        demo.eq("全角冒号 群广播： 归一后匹配 群广播:",
//                RegexUtil.match("群广播:(.*)", "群广播\uFF1A你好", RegexFlag.NORMALIZE, RegexFlag.FIND)
//                        .getData().group(1), "你好");
//        demo.ok("不开 NORMALIZE 时全角冒号不匹配",
//                RegexUtil.match("群广播:(.*)", "群广播\uFF1A你好", RegexFlag.FIND).isMatched(), false);
//
//        /* ---------------- 16 ---------------- */
//        demo.section("16. BLANK_UNMATCHED：空白输入直接判不匹配");
//        demo.ok("matches(\"\\\\d*\", \"\") 空串可被 \\\\d* 命中",
//                RegexUtil.matches("\\d*", ""), true);
//        demo.ok("matches(\"\\\\d*\", \"\", BLANK_UNMATCHED) 被拦下",
//                RegexUtil.matches("\\d*", "", RegexFlag.BLANK_UNMATCHED), false);
//        demo.ok("match(\"\\\\d*\", \"   \", BLANK_UNMATCHED) 被拦下",
//                RegexUtil.match("\\d*", "   ", RegexFlag.BLANK_UNMATCHED).isMatched(), false);
//
//        /* ---------------- 17 ---------------- */
//        demo.section("17. IGNORE_CASE 会削弱 [A-Z] 校验（这正是正则类 API 默认区分大小写的原因）");
//        demo.ok("match(\"[A-Z]{3}\", \"abc\") 默认不命中",
//                RegexUtil.match("[A-Z]{3}", "abc").isMatched(), false);
//        demo.ok("match(\"[A-Z]{3}\", \"abc\", IGNORE_CASE) 被放行，校验失效",
//                RegexUtil.match("[A-Z]{3}", "abc", RegexFlag.IGNORE_CASE).isMatched(), true);
//
//        /* ---------------- 18 ---------------- */
//        demo.section("18. LITERAL：正则按字面量处理");
//        demo.ok("match(\"a.b\", \"axb\") 默认 . 是通配", RegexUtil.match("a.b", "axb").isMatched(), true);
//        demo.ok("match(\"a.b\", \"axb\", LITERAL) 不命中", RegexUtil.match("a.b", "axb", RegexFlag.LITERAL).isMatched(), false);
//        demo.ok("match(\"a.b\", \"a.b\", LITERAL) 命中", RegexUtil.match("a.b", "a.b", RegexFlag.LITERAL).isMatched(), true);
//        demo.ok("match(\"1+1\", \"1+1\", LITERAL) 命中", RegexUtil.match("1+1", "1+1", RegexFlag.LITERAL).isMatched(), true);
//
//        /* ---------------- 19 ---------------- */
//        demo.section("19. DOT_ALL：跨行匹配");
//        demo.ok("match(\"a.*b\", \"a\\nb\") 默认不命中", RegexUtil.match("a.*b", "a\nb").isMatched(), false);
//        demo.ok("match(\"a.*b\", \"a\\nb\", DOT_ALL) 命中",
//                RegexUtil.match("a.*b", "a\nb", RegexFlag.DOT_ALL).isMatched(), true);
//
//        /* ---------------- 20 ---------------- */
//        demo.section("20. findAll：全文扫描抽取");
//        List<RegexMatch> all20 = RegexUtil.findAll("\\d+", "1a22b333");
//        demo.eq("findAll(\"\\\\d+\", \"1a22b333\") 命中数", all20.size(), 3);
//        demo.eq("  第一个", all20.get(0).value(), "1");
//        demo.eq("  第二个", all20.get(1).value(), "22");
//        demo.eq("  第三个", all20.get(2).value(), "333");
//
//        List<RegexMatch> urls = RegexUtil.findAll("https?://\\S+", "看这个 https://a.com 和 http://b.cn 谢谢");
//        demo.eq("从自由文本抽 URL 数量", urls.size(), 2);
//        demo.eq("  第一个 URL", urls.get(0).value(), "https://a.com");
//        demo.eq("  第二个 URL", urls.get(1).value(), "http://b.cn");
//
//        demo.eq("findAll 无命中返回空列表", RegexUtil.findAll("\\d+", "abc").size(), 0);
//        demo.eq("findAll(null) 返回空列表", RegexUtil.findAll("\\d+", null).size(), 0);
//
//        /* ---------------- 21 ---------------- */
//        demo.section("21. MatchResult.fail：参数不合法时带回提示语");
//        MatchResult<RegexMatch> fail = MatchResult.fail("错误的参数[abc]，请输入整数");
//        demo.ok("fail() 的 isMatched()", fail.isMatched(), false);
//        demo.eq("fail() 的 getMsg()", fail.getMsg(), "错误的参数[abc]，请输入整数");
//        demo.eq("fail() 的 getData()", fail.getData(), null);
//
//        MatchResult<RegexMatch> ok21 = RegexUtil.match("(\\d+)", "42");
//        demo.ok("命中时 msg 为 null", ok21.getMsg() == null, true);
//
//        /* ---------------- 22 ---------------- */
//        demo.section("22. Pattern 缓存：同一正则不重复编译");
//        RegexUtil.match("^cache-(\\d+)$", "cache-0");
//        int before = cacheSize();
//        for (int i = 0; i < 1000; i++) {
//            RegexUtil.match("^cache-(\\d+)$", "cache-" + i);
//        }
//        demo.eq("连续 1000 次同正则匹配后缓存条目数不变", cacheSize(), before);
//        demo.ok("缓存条目数在上限内", cacheSize() < MAX_CACHE, true);
//
//        /* ---------------- 23 ---------------- */
//        demo.section("23. 非法正则：match 快速失败，matchLenient 降级");
//        demo.throwsIae("match(\"([\", \"x\") 抛异常", () -> RegexUtil.match("([", "x"));
//        demo.ok("matchLenient(\"([\", \"x\") 降级为未命中",
//                RegexUtil.matchLenient("([", "x").isMatched(), false);
//        demo.throwsIae("match(null, \"x\") 抛异常", () -> RegexUtil.match(null, "x"));
//
//        /* ---------------- 24 ---------------- */
//        demo.section("24. 真实 handler 场景模拟");
//
//        demo.eq("[WordStripAddHandler] 添加词条你好答世界 -> keyWord",
//                RegexUtil.match("添加词条(.*?)答", "添加词条你好答世界", RegexFlag.FIND).getData().group(1), "你好");
//        demo.eq("[WordStripAddHandler] 添加词条你好答世界 -> answer",
//                RegexUtil.match("添加词条(.*?)答", "添加词条你好答世界", RegexFlag.FIND).getData().restTrimmed(), "世界");
//
//        MatchResult<RegexMatch> pixr = RegexUtil.command("pixr", "PIXR 白丝,黑丝");
//        demo.eq("[PixivRHandler] PIXR 白丝,黑丝 -> tags",
//                pixr.getData().restSplit("[,，]"), List.of("白丝", "黑丝"));
//
//        demo.eq("[BilibiliLiveSubscribeHandler] b站订阅123456 -> uid",
//                RegexUtil.match("^(?:b站订阅|订阅b站直播|订阅b站up|订阅b站)\\s*(\\d+)$",
//                        "B站订阅123456", RegexFlag.IGNORE_CASE).getData().longGroup(1), 123456L);
//        demo.ok("[BilibiliLiveSubscribeHandler] 非法 uid 返回 null",
//                RegexUtil.match("^(?:b站订阅)\\s*(\\d+)$", "b站订阅abc").isMatched(), false);
//
//        String expressRegex = "(?:查快递|查询快递|快递查询)[\\s\\u3000]*(?<nu>[A-Za-z0-9]{8,25})";
//        demo.eq("[ExpressQueryHandler] 查快递 435470336917036 -> 单号（命名组直取）",
//                RegexUtil.match(expressRegex, "查快递 435470336917036").getData().group("nu"),
//                "435470336917036");
//        demo.eq("[ExpressQueryHandler] 查快递435470336917036（无分隔空格）也命中",
//                RegexUtil.match(expressRegex, "查快递435470336917036").getData().group("nu"),
//                "435470336917036");
//        demo.ok("[ExpressQueryHandler] 单号内夹空格整条不命中，不做清洗兜底",
//                RegexUtil.match(expressRegex, "查快递 435 470 336 917 036").isMatched(), false);
//        demo.ok("[ExpressQueryHandler] 单号带符号整条不命中",
//                RegexUtil.match(expressRegex, "查快递 435470336917036!").isMatched(), false);
//        demo.ok("[ExpressQueryHandler] 命令后跟多个词整条不命中",
//                RegexUtil.match(expressRegex, "查快递 435470336917036 123").isMatched(), false);
//        demo.ok("[ExpressQueryHandler] 只发命令也不再命中，不再回用法提示",
//                RegexUtil.match(expressRegex, "查快递").isMatched(), false);
//
//        demo.eq("[FindGroupChatHandler] 聊天记录3天 -> num",
//                RegexUtil.match("聊天记录(\\d+)天", "聊天记录3天").getData().intGroup(1), 3);
//        demo.ok("[FindGroupChatHandler] 聊天记录abc天 正则层面不命中",
//                RegexUtil.match("聊天记录(\\d+)天", "聊天记录abc天").isMatched(), false);
//        demo.ok("[FindGroupChatHandler] 聊天记录 3天（带空格）需要用 SEP 拼接",
//                RegexUtil.match("聊天记录\\s*(\\d+)\\s*天", "聊天记录 3天").isMatched(), true);
//
//        demo.eq("[JmcomicHandler] jm123456 -> aid",
//                RegexUtil.command("jm", "jm123456").getData().longRest(), 123456L);
//        demo.eq("[MusicCardHandler] 点歌晴天 -> 歌名",
//                RegexUtil.command("点歌", "点歌晴天").getData().restTrimmed(), "晴天");
//        demo.ok("[ShowFunctionHandler] 所有功能 整串校验",
//                RegexUtil.matches("所有功能|显示所有功能", "所有功能"), true);
//
//        /* ---------------- 25 ---------------- */
//        demo.section("25. 综合：一条消息同时命中多个 handler 的形态");
//        String msg = "点歌 千本樱";
//        demo.ok("无参数命令 状态 不命中该消息", RegexUtil.matches("状态", msg), false);
//        demo.eq("命令 点歌 命中并拿到参数",
//                RegexUtil.command("点歌", msg).getData().restTrimmed(), "千本樱");
//        demo.ok("正则 点歌(.*) 整串命中",
//                RegexUtil.match("点歌\\s*(.*)", msg).isMatched(), true);
//
//        System.out.println();
//        System.out.println("════════════════════════════════════════════════════════════");
//        System.out.printf(" 自检结束：通过 %d，失败 %d%n", demo.pass, demo.fail);
//        System.out.println(demo.fail == 0 ? " 结果：全部通过" : " 结果：存在失败用例，请检查上方 [FAIL] 行");
//        System.out.println("════════════════════════════════════════════════════════════");
//    }
//
//    /** 自检辅助：记录通过/失败并打印对齐的用例行。 */
//    private static final class Demo {
//
//        private int pass;
//        private int fail;
//
//        void section(String title) {
//            System.out.println();
//            System.out.println("── " + title + " ──");
//        }
//
//        void ok(String expr, boolean actual, boolean expected) {
//            check(expr, String.valueOf(actual), String.valueOf(expected));
//        }
//
//        void eq(String expr, Object actual, Object expected) {
//            check(expr, String.valueOf(actual), String.valueOf(expected));
//        }
//
//        void throwsIae(String expr, Runnable action) {
//            try {
//                action.run();
//                fail++;
//                System.out.println("  [FAIL] " + expr + "  =>  未抛异常");
//            } catch (IllegalArgumentException e) {
//                pass++;
//                System.out.println("  [OK]   " + expr + "  =>  IllegalArgumentException: " + e.getMessage());
//            }
//        }
//
//        private void check(String expr, String actual, String expected) {
//            if (Objects.equals(actual, expected)) {
//                pass++;
//                System.out.println("  [OK]   " + expr + "  =>  " + actual);
//            } else {
//                fail++;
//                System.out.println("  [FAIL] " + expr + "  =>  " + actual + "  （期望 " + expected + "）");
//            }
//        }
//    }
}
