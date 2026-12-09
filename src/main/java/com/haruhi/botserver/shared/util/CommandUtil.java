package com.haruhi.botserver.shared.util;

import org.apache.commons.lang3.StringUtils;

import java.util.Arrays;
import java.util.List;

/**
 * 指令匹配工具。
 * <p>
 * 两种取值模型：
 * <ul>
 *     <li>默认——去掉别名后按空白切参数，返回 {@code List<String>}（{@link #matchCommand}）；</li>
 *     <li>{@link CommandSpec#restAsText()}——去掉别名后剩余文本整体是唯一参数，
 *         用于"正文就是一句自然语言"的命令，{@link #matchText} 是它的快捷入口。</li>
 * </ul>
 */
public final class CommandUtil {

    private CommandUtil() {
    }

    /**
     * 整串等值匹配，多个候选命令用竖线分隔，例如 {@code eq(input, "签到|打卡")}。
     */
    public static MatchResult eq(String input, String command) {
        if (input == null || command == null) {
            return MatchResult.unmatched();
        }
        return eq(input, command.split("\\|"));
    }

    /**
     * 整串等值匹配，忽略大小写。
     * <p>
     * {@code input} 为 null 时直接不命中；{@code command} 里的 null 元素会被跳过。
     */
    public static MatchResult eq(String input, String... command) {
        if (input == null || command == null) {
            return MatchResult.unmatched();
        }
        for (String s : command) {
            if (s != null && s.equalsIgnoreCase(input.trim())) {
                return MatchResult.matched();
            }
        }
        return MatchResult.unmatched();
    }

    /**
     * 按规格匹配命令并校验参数。
     * <p>
     * 返回值的三种状态要分清：
     * <ul>
     *     <li>{@code matched} + 参数列表：命中且参数全部合法。命令后面没有参数时返回空列表，
     *         不是 null。</li>
     *     <li>{@code fail} + 提示语：<b>是这条命令</b>，但参数数量或格式不对。提示语可直接回给用户，
     *         也可以只写日志——{@code MessageDispatcher} 只看 boolean 返回值，不会自动发送它。</li>
     *     <li>{@code unmatched}：不是这条命令，静默让位给后面的 handler。</li>
     * </ul>
     * 三者分开的意义就在这：以前只有"命中/不命中"，"是这条命令但参数写错了"和"不是这条命令"
     * 混在一起，前者只能静默，用户永远等不到一句"用法不对"。
     *
     * @param input 原始消息文本
     * @param spec  命令规格
     * @return 匹配结果，永不返回 null
     */
    public static MatchResult<List<String>> matchCommand(String input, CommandSpec spec) {
        if (input == null || spec == null || spec.aliases().isEmpty()) {
            return MatchResult.unmatched();
        }
        String text = spec.trimInput() ? input.strip() : input;
        if (text.isEmpty()) {
            return MatchResult.unmatched();
        }
        for (String alias : spec.aliases()) {
            if (!StringUtils.startsWithIgnoreCase(text, alias)) {
                continue;
            }
            String rest = text.substring(alias.length());
            List<String> args = spec.isRestAsText() ? splitRest(rest) : splitArgs(rest, spec);
            if (!spec.acceptsCount(args.size())) {
                return MatchResult.fail(spec.countFailMsg(args.size()));
            }
            int checkCount = Math.min(args.size(), spec.argSpecs().size());
            for (int i = 0; i < checkCount; i++) {
                ArgSpec argSpec = spec.argSpecs().get(i);
                if (argSpec == null || argSpec.isAny()) {
                    continue;
                }
                String value = args.get(i);
                String reason = argSpec.check(value);
                if (reason != null) {
                    return MatchResult.fail(spec.argFailMsg(i, value, argSpec, reason));
                }
            }
            return MatchResult.matched(args);
        }
        return MatchResult.unmatched();
    }

    /**
     * 切出命令后面的参数。
     * <p>
     * 先 {@code strip()} 用的是 {@link String#strip()} 而不是 {@code trim()}：
     * {@code trim()} 只处理 U+0020 及以下，中文输入法打的全角空格会原样留下，
     * 于是"jm　123"会拿到一个 {@code "\u3000123"} 当参数。
     */
    private static List<String> splitArgs(String rest, CommandSpec spec) {
        String trimmed = rest.strip();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(spec.separator().split(trimmed))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /**
     * 整段取值：剩余文本只 strip，不切分，结果最多一个元素。
     * <p>
     * 空判定与 {@link #splitArgs} 保持一致，所以"命令后面只有空白"在两种模式下
     * 都是空列表而不是 {@code [""]}——数量校验（如 {@code argCount(1)}）才能给出
     * "应为 1 个，实际 0 个"这种准确提示。
     * <p>
     * 内部换行、连续空格、标点间距全部原样保留：这些正是"切了再拼"拼不回来的东西。
     */
    private static List<String> splitRest(String rest) {
        String trimmed = rest.strip();
        return trimmed.isEmpty() ? List.of() : List.of(trimmed);
    }

    /**
     * 整段取值版入口，直接拿字符串而不是 {@code List<String>}。
     * <p>
     * 配合 {@link CommandSpec#restAsText()} 使用，省掉 handler 侧的 {@code getArg(0)}：
     * <pre>{@code
     * private static final CommandSpec QWEN = CommandSpec.aliases("qw")
     *         .restAsText()
     *         .argCount(1)
     *         .usage("qw 你的问题");
     *
     * MatchResult<String> r = CommandUtil.matchText(message.getText(-1), QWEN);
     * }</pre>
     * 约定：
     * <ul>
     *     <li>未命中时沿用 {@code matchCommand} 的三态：{@code unmatched} 的 msg 为 null，
     *         {@code fail} 的 msg 是可回给用户的提示语；</li>
     *     <li>命中但规格允许 0 个参数（{@code argCountAny(0, 1)} 且没写正文）时，
     *         返回 {@code matched} 且 {@code data} 为 {@code null}——这是"命中但没有正文"，
     *         不是"没命中"，调用方靠 {@code isMatched()} 区分；</li>
     *     <li>规格没开 {@code restAsText} 时也能用，等价于取第 1 个参数。</li>
     * </ul>
     *
     * @param input 原始消息文本
     * @param spec  命令规格
     * @return 匹配结果，永不返回 null
     */
    public static MatchResult<String> matchText(String input, CommandSpec spec) {
        MatchResult<List<String>> result = matchCommand(input, spec);
        if (!result.isMatched()) {
            return MatchResult.fail(result.getMsg());
        }
        return MatchResult.matched(result.getArg(0));
    }

    public static void main(String[] args) {
        MatchResult<List<String>> result = CommandUtil.matchCommand("jm 123 ZIp", CommandSpec.aliases("jm|禁漫")
                .restAsText()
                .arg(0,ArgSpec.any().maxLen(3)));
        String arg = result.getArg(0);

        MatchResult<String> result1 = CommandUtil.matchText("jm 123 ZIp", CommandSpec.aliases("jm|禁漫")
                .restAsText()
                .arg(0,ArgSpec.any().maxLen(2)));
        String data = result1.getData();


        MatchResult<List<String>> matchResult = CommandUtil.matchCommand("弹幕词云 1124vgwe", CommandSpec.aliases("弹幕词云")
                .argCount(1));

    }
}
