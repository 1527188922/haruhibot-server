package com.haruhi.botserver.shared.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CommandUtil} + {@link CommandSpec} + {@link ArgSpec} 的行为约束。
 * <p>
 * 用真实的四个调用点做样本（jm 下载、导出群聊记录、快递查询、点歌），
 * 每个用例对应一处曾经写在 handler 里的手写校验。
 */
class CommandUtilTest {

    /** jm：1 个或 2 个参数，第 2 段只允许 zip/pdf。 */
    private static final CommandSpec JM = CommandSpec.aliases("jm|禁漫")
            .argCountAny(1, 2)
            .arg(0, ArgSpec.any())
            .arg(1, ArgSpec.oneOf("zip", "pdf"))
            .usage("jm 本子id [zip|pdf]");

    /** 导出群聊记录：0 个或 1 个参数，给了就必须是纯数字。 */
    private static final CommandSpec EXPORT = CommandSpec.aliases(
                    "导出聊天|导出聊天记录|导出聊天记录excel|导出聊天excel|生成聊天excel")
            .argCountAny(0, 1)
            .arg(0, ArgSpec.numeric());

    /** 快递：必须 1 个参数，8~25 位字母或数字。 */
    private static final CommandSpec EXPRESS = CommandSpec.aliases("查快递|查询快递|快递查询")
            .argCount(1)
            .arg(0, ArgSpec.alnum(8, 25))

            .usage("查快递 单号");

    @Test
    @DisplayName("基础切分：连续空格不产生空参数")
    void split() {
        MatchResult<List<String>> r = CommandUtil.matchCommand("jm 13   zip", JM);
        assertTrue(r.isMatched());
        assertEquals(List.of("13", "zip"), r.getData());
    }

    @Test
    @DisplayName("全角空格与 tab 也能切分（原来只认半角空格）")
    void splitFullWidthSpace() {
        MatchResult<List<String>> r = CommandUtil.matchCommand("禁漫\u3000123\u3000ZIP", JM);
        assertTrue(r.isMatched(), "全角空格应当能切开参数");
        assertEquals(List.of("123", "ZIP"), r.getData());

        MatchResult<List<String>> tab = CommandUtil.matchCommand("jm\t123", JM);
        assertTrue(tab.isMatched());
        assertEquals(List.of("123"), tab.getData());
    }

    @Test
    @DisplayName("别名按长度降序：导出聊天记录不会被导出聊天抢走")
    void aliasLongestFirst() {
        MatchResult<List<String>> r = CommandUtil.matchCommand("导出聊天记录 1234567890123", EXPORT);
        assertTrue(r.isMatched());
        assertEquals(List.of("1234567890123"), r.getData());

        MatchResult<List<String>> excel = CommandUtil.matchCommand("导出聊天记录excel", EXPORT);
        assertTrue(excel.isMatched(), "长别名应优先命中，剩余文本为空");
        assertTrue(excel.getData().isEmpty());
    }

    @Test
    @DisplayName("首尾空白被 strip，命令仍可命中")
    void trimInput() {
        assertTrue(CommandUtil.matchCommand("  jm 123  ", JM).isMatched());
    }

    @Test
    @DisplayName("参数数量严格相等：少一个算未命中")
    void strictCount() {
        MatchResult<List<String>> r = CommandUtil.matchCommand("查快递", EXPRESS);
        assertFalse(r.isMatched());
        assertNotNull(r.getMsg());
        assertTrue(r.getMsg().contains("应为 1 个"));
        assertTrue(r.getMsg().contains("用法：查快递 单号"));
    }

    @Test
    @DisplayName("参数数量是多个合法值时，用 argCountAny 表达")
    void countAny() {
        assertTrue(CommandUtil.matchCommand("jm 123", JM).isMatched());
        assertTrue(CommandUtil.matchCommand("jm 123 zip", JM).isMatched());
        assertFalse(CommandUtil.matchCommand("jm", JM).isMatched(), "0 个参数不允许");
        assertFalse(CommandUtil.matchCommand("jm 1 2 3", JM).isMatched(), "3 个参数不允许");
    }

    @Test
    @DisplayName("候选值校验：忽略大小写，失败给出可选范围")
    void oneOf() {
        MatchResult<List<String>> ok = CommandUtil.matchCommand("jm 123 PDF", JM);
        assertTrue(ok.isMatched());
        assertEquals("PDF", ok.getArg(1));

        MatchResult<List<String>> bad = CommandUtil.matchCommand("jm 123 zipz", JM);
        assertFalse(bad.isMatched());
        assertTrue(bad.getMsg().contains("第2个参数[zipz]"));
        assertTrue(bad.getMsg().contains("只能是 zip/pdf"));
    }

    @Test
    @DisplayName("长度 + 字符集组合校验")
    void lengthAndCharset() {
        assertTrue(CommandUtil.matchCommand("查快递 EA123456789CN", EXPRESS).isMatched());

        MatchResult<List<String>> tooShort = CommandUtil.matchCommand("查快递 123", EXPRESS);
        assertFalse(tooShort.isMatched());
        assertTrue(tooShort.getMsg().contains("长度需为 8~25 个字符"));

        MatchResult<List<String>> symbol = CommandUtil.matchCommand("查快递 12345678-A", EXPRESS);
        assertFalse(symbol.isMatched());
        assertTrue(symbol.getMsg().contains("必须是字母或数字"));
    }

    @Test
    @DisplayName("纯数字按 ASCII 判定，全角数字不算")
    void numericIsAscii() {
        assertFalse(CommandUtil.matchCommand("导出聊天记录 \uFF11\uFF12\uFF13", EXPORT).isMatched());
        assertTrue(CommandUtil.matchCommand("导出聊天记录 123", EXPORT).isMatched());
    }

    @Test
    @DisplayName("正则默认区分大小写，ignoreCase 才放开")
    void regexCase() {
        CommandSpec upper = CommandSpec.aliases("x").argCount(1).arg(0, ArgSpec.regex("[A-Z]{3}"));
        assertTrue(CommandUtil.matchCommand("x ABC", upper).isMatched());
        assertFalse(CommandUtil.matchCommand("x abc", upper).isMatched());

        CommandSpec ignore = CommandSpec.aliases("x").argCount(1).arg(0, ArgSpec.regex("[A-Z]{3}").ignoreCase());
        assertTrue(CommandUtil.matchCommand("x abc", ignore).isMatched());
    }

    @Test
    @DisplayName("自定义断言 + 自定义失败原因 + 参数名")
    void custom() {
        CommandSpec page = CommandSpec.aliases("pix")
                .argCount(1)
                .arg(0, ArgSpec.numeric().label("页码")
                        .custom(v -> Integer.parseInt(v) <= 100, "不能超过 100 页"));

        assertTrue(CommandUtil.matchCommand("pix 100", page).isMatched());

        MatchResult<List<String>> bad = CommandUtil.matchCommand("pix 101", page);
        assertFalse(bad.isMatched());
        assertEquals("参数[页码=101]不合法：不能超过 100 页", bad.getMsg());
    }

    @Test
    @DisplayName("自定义断言的失败原因不外溢到内置校验")
    void customReasonScope() {
        CommandSpec page = CommandSpec.aliases("pix")
                .argCount(1)
                .arg(0, ArgSpec.numeric().label("页码")
                        .custom(v -> Integer.parseInt(v) <= 100, "不能超过 100 页"));

        assertTrue(CommandUtil.matchCommand("pix 9a", page).getMsg().contains("必须是纯数字"));
        assertTrue(CommandUtil.matchCommand("pix 101", page).getMsg().contains("不能超过 100 页"));
    }

    @Test
    @DisplayName("中间段可显式跳过；规则多于参数时多余规则不生效")
    void indexAlignment() {
        CommandSpec spec = CommandSpec.aliases("a")
                .argCount(2)
                .arg(0, ArgSpec.any())
                .arg(1, ArgSpec.numeric());

        assertTrue(CommandUtil.matchCommand("a foo 12", spec).isMatched());

        CommandSpec extra = CommandSpec.aliases("b")
                .argCount(1)
                .arg(0, ArgSpec.numeric())
                .arg(1, ArgSpec.oneOf("zip"));   // 永远用不上
        assertTrue(CommandUtil.matchCommand("b 12", extra).isMatched());
    }

    @Test
    @DisplayName("不是这条命令：unmatched 且没有提示语")
    void notMyCommand() {
        MatchResult<List<String>> r = CommandUtil.matchCommand("点歌 晴天", JM);
        assertFalse(r.isMatched());
        assertNull(r.getMsg(), "unmatched 不应带提示语，否则会和 fail 混在一起");
        assertNull(r.getData());
    }

    @Test
    @DisplayName("命令本身命中但没有参数：返回空列表而不是 null")
    void commandOnly() {
        MatchResult<List<String>> r = CommandUtil.matchCommand("导出聊天记录", EXPORT);
        assertTrue(r.isMatched());
        assertNotNull(r.getData());
        assertTrue(r.getData().isEmpty());
    }

    @Test
    @DisplayName("导出聊天：不带群号导出本群，带了就必须是纯数字")
    void exportChatRecordSpec() {
        CommandSpec spec = CommandSpec.aliases(
                        "导出聊天|导出聊天记录|导出聊天记录excel|导出聊天excel|生成聊天excel")
                .argCountAny(0, 1)
                .arg(0, ArgSpec.numeric().label("群号"))
                .usage("导出聊天 [群号]，不填则导出本群");

        // 不带参数：命中，且没有第 1 段参数，handler 侧回退到当前群
        MatchResult<List<String>> none = CommandUtil.matchCommand("导出聊天", spec);
        assertTrue(none.isMatched());
        assertNull(none.getArg(Long.class, 0));

        // 带参数：解析出目标群
        MatchResult<List<String>> given = CommandUtil.matchCommand("导出聊天记录 987654321", spec);
        assertTrue(given.isMatched());
        assertEquals(Long.valueOf(987654321L), given.getArg(Long.class, 0));

        // 长别名优先，且剩余为空
        assertTrue(CommandUtil.matchCommand("导出聊天记录excel", spec).isMatched());

        // 参数不合法：fail + 提示语，取代原来的 try/catch + unmatched
        MatchResult<List<String>> bad = CommandUtil.matchCommand("导出聊天 abc", spec);
        assertFalse(bad.isMatched());
        assertTrue(bad.getMsg().contains("参数[群号=abc]"));
        assertTrue(bad.getMsg().contains("必须是纯数字"));

        assertFalse(CommandUtil.matchCommand("导出聊天 111 222", spec).isMatched());
    }

    @Test
    @DisplayName("参数不存在返回 null / 默认值；类型转换失败抛 IllegalArgumentException")
    void getArgAndDefaults() {
        CommandSpec spec = CommandSpec.aliases("x").argCountAny(0, 1).arg(0, ArgSpec.any());

        MatchResult<List<String>> numeric = CommandUtil.matchCommand("x 123", spec);
        assertEquals(123L, numeric.getArg(Long.class, 0));
        assertEquals(123L, numeric.getArg(Long.class, 0, 9L));
        assertEquals("123", numeric.getArg(0, "d"));

        // 参数不存在：null 版返回 null，带默认值版返回默认值
        MatchResult<List<String>> none = CommandUtil.matchCommand("x", spec);
        assertNull(none.getArg(Long.class, 0));
        assertEquals(9L, none.getArg(Long.class, 0, 9L));
        assertEquals("d", none.getArg(0, "d"));
        assertEquals("d", none.getArg(5, "d"), "越界同样走默认值");
        assertNull(none.getArg(Long.class, 0, null));

        // 参数存在但不可转换：一律抛异常，默认值不兜底
        MatchResult<List<String>> text = CommandUtil.matchCommand("x abc", spec);
        assertThrows(IllegalArgumentException.class, () -> text.getArg(Long.class, 0));
        assertThrows(IllegalArgumentException.class, () -> text.getArg(Integer.class, 0));
        assertThrows(IllegalArgumentException.class, () -> text.getArg(Long.class, 0, 9L),
                "填错不能被默认值静默修掉");
        assertEquals("abc", text.getArg(0));
        assertEquals("abc", text.getArg(0, "d"));
    }

    @Test
    @DisplayName("空输入 / 空别名 / null 规格都不命中，且不抛异常")
    void nullSafety() {
        assertFalse(CommandUtil.matchCommand(null, JM).isMatched());
        assertFalse(CommandUtil.matchCommand("jm 1", null).isMatched());
        assertFalse(CommandUtil.matchCommand("jm 1", CommandSpec.aliases((String) null)).isMatched());
        assertFalse(CommandUtil.matchCommand("", JM).isMatched());
    }

    /* ==================== restAsText / matchText ==================== */

    /**
     * 千问类命令：正文是一句自然语言，整段取值，不按空白切。
     * 框架不做别名边界检查，所以别名必须自己起得足够独特（这里用 "qw" 只为对齐现有触发词）。
     */
    private static final CommandSpec ASK = CommandSpec.aliases("qw")
            .restAsText()
            .argCount(1)
            .arg(0, ArgSpec.any().maxLen(2000).label("问题"))
            .usage("qw 你的问题");

    @Test
    @DisplayName("整段取值：剩余文本是一个参数，连续空格与全角空格都不切")
    void restAsTextKeepsSentence() {
        MatchResult<String> r = CommandUtil.matchText("qw  帮我写个冒泡排序 加点注释", ASK);
        assertTrue(r.isMatched());
        assertEquals("帮我写个冒泡排序 加点注释", r.getData());

        MatchResult<List<String>> list = CommandUtil.matchCommand("qw  帮我写个冒泡排序 加点注释", ASK);
        assertEquals(1, list.getData().size(), "切分模式下这里是 2 个参数");

        MatchResult<String> fullWidth = CommandUtil.matchText("qw\u3000你好\u3000", ASK);
        assertTrue(fullWidth.isMatched());
        assertEquals("你好", fullWidth.getData(), "全角空格既当分隔也当首尾空白");
    }

    @Test
    @DisplayName("整段取值保留多行正文与内部连续空格，不压平")
    void restAsTextKeepsNewlines() {
        MatchResult<String> r = CommandUtil.matchText("qw 第一行\n第二行  第三行", ASK);
        assertTrue(r.isMatched());
        assertEquals("第一行\n第二行  第三行", r.getData());
    }

    @Test
    @DisplayName("整段取值下 argCount(1) 仍然生效：只有空白算 fail，并带用法提示")
    void restAsTextEmptyBody() {
        MatchResult<String> r = CommandUtil.matchText("qw   ", ASK);
        assertFalse(r.isMatched(), "正文为空不是静默未命中");
        assertNotNull(r.getMsg());
        assertTrue(r.getMsg().contains("应为 1 个"));
        assertTrue(r.getMsg().contains("用法：qw 你的问题"));
    }

    @Test
    @DisplayName("整段取值 + argCountAny(0,1)：命中但没有正文时 data 为 null")
    void restAsTextOptionalBody() {
        CommandSpec clearable = CommandSpec.aliases("qw").restAsText().argCountAny(0, 1);

        MatchResult<String> bare = CommandUtil.matchText("qw", clearable);
        assertTrue(bare.isMatched(), "允许 0 个参数时裸命令算命中");
        assertNull(bare.getData(), "命中但没有正文：data 为 null，而不是未命中");

        assertEquals("你好", CommandUtil.matchText("qw 你好", clearable).getData());
    }

    @Test
    @DisplayName("整段取值照样走 ArgSpec：超长正文被拦下")
    void restAsTextArgSpec() {
        CommandSpec shortAsk = CommandSpec.aliases("qw").restAsText().argCount(1)
                .arg(0, ArgSpec.any().maxLen(5).label("问题"));

        assertTrue(CommandUtil.matchText("qw 12345", shortAsk).isMatched());

        MatchResult<String> tooLong = CommandUtil.matchText("qw 123456", shortAsk);
        assertFalse(tooLong.isMatched());
        assertTrue(tooLong.getMsg().contains("参数[问题=123456]"));
        assertTrue(tooLong.getMsg().contains("长度不能超过 5 个字符"));
    }

    @Test
    @DisplayName("matchText 三态与向后兼容：未命中 msg 为 null；没开 restAsText 时取第一个参数")
    void matchTextStates() {
        MatchResult<String> unmatched = CommandUtil.matchText("点歌 晴天", ASK);
        assertFalse(unmatched.isMatched());
        assertNull(unmatched.getMsg(), "unmatched 仍不带提示语，语义与 matchCommand 一致");
        assertNull(unmatched.getData());

        assertFalse(CommandUtil.matchText(null, ASK).isMatched());

        CommandSpec split = CommandSpec.aliases("jm").argCountAny(1, 2);
        assertEquals("123", CommandUtil.matchText("jm 123 zip", split).getData(),
                "切分模式下 matchText 等价于取第 1 个参数");
        assertEquals("123", CommandUtil.matchCommand("jm 123 zip", split).getArg(0));
    }

    /* ==================== handler 侧踩过的坑 ==================== */

    /** pixiv："pix" 裸命令 = 随机看图，0 个参数必须是合法形态。 */
    private static final CommandSpec PIX = CommandSpec.aliases("pix").argCountBetween(0, 20);

    @Test
    @DisplayName("argCountBetween 下限为 0：裸命令命中且参数为空列表")
    void bareCommandWithMinZero() {
        MatchResult<List<String>> bare = CommandUtil.matchCommand("pix", PIX);
        assertTrue(bare.isMatched());
        assertNotNull(bare.getData());
        assertTrue(bare.getData().isEmpty(), "0 个参数返回空列表，handler 侧据此走随机分支");

        assertEquals(List.of("猫娘", "少女"), CommandUtil.matchCommand("pix 猫娘 少女", PIX).getData());

        // 下限写成 1 时裸命令会被打成 fail（修复前的 bug），handler 只把 matched 当命中，于是静默无响应
        CommandSpec minOne = CommandSpec.aliases("pix").argCountBetween(1, 20);
        MatchResult<List<String>> fail = CommandUtil.matchCommand("pix", minOne);
        assertFalse(fail.isMatched());
        assertTrue(fail.getMsg().contains("应为 1~20 个"));
    }

    @Test
    @DisplayName("别名不做边界检查：pix 会命中 pixr，靠权重让 pixr 的 handler 先消费")
    void aliasHasNoBoundary() {
        assertEquals(List.of("r"), CommandUtil.matchCommand("pixr", PIX).getData(),
                "框架只做 startsWith，所以 pixr 的余下文本会被当成参数");
        assertEquals(List.of("r", "猫娘"), CommandUtil.matchCommand("pixr 猫娘", PIX).getData());
        // 结论：pix 的 handler 权重必须低于 pixr/pix统计，否则会把它们的命令当成 tag 查询
    }

    @Test
    @DisplayName("rawMessage 带 CQ 前缀时前缀匹配失效——命令文本必须取 getText(-1)")
    void cqPrefixedRawMessageMisses() {
        CommandSpec del = CommandSpec.aliases("/删除词条|删除词条").restAsText().argCount(1);

        assertTrue(CommandUtil.matchText("删除词条 abc", del).isMatched());

        MatchResult<String> ated = CommandUtil.matchText("[CQ:at,qq=123] 删除词条 abc", del);
        assertFalse(ated.isMatched(), "@机器人后 rawMessage 是 CQ 码串，别名已不在开头");
        assertNull(ated.getMsg(), "这是 unmatched，不是 fail");
    }
}
