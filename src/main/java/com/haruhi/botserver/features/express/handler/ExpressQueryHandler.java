package com.haruhi.botserver.features.express.handler;

import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.express.client.model.baidu.ExpressDetailResp;
import com.haruhi.botserver.features.express.service.BaiduExpressService;
import com.haruhi.botserver.infrastructure.image.HtmlToImageUtils;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.CommonUtil;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import com.haruhi.botserver.shared.util.RegexFlag;
import com.haruhi.botserver.shared.util.RegexMatch;
import com.haruhi.botserver.shared.util.RegexUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.nodes.Entities;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 快递查询
 * <p>
 * 用法：{@code 查快递 快递单号}，命令与单号之间可以有空格也可以没有，
 * {@code 查快递435470336917036} 与 {@code 查快递 435470336917036} 等价。
 * 单号必须是连续的 8~25 位字母或数字，中间带空格、符号都算未命中。
 * <p>
 * 命令与单号由同一条正则（{@link #QUERY_REGEX}）整串匹配，所以"匹配上"就意味着单号格式合法；
 * 只发命令、或参数不像单号时直接不命中，交给后面的 handler，不再回用法/格式提示。
 * <p>
 * 先调 get_com 根据单号识别快递公司，再把公司code作为 get_detail 的 com 入参查询物流详情。
 * 结果优先渲染成html再转成图片发送；转图片失败时降级为合并转发，每条物流记录一个item。
 * <p>
 * 本类用到的正则全部定义在下方常量区，不散落在方法体里，也不放到 {@code RegexEnum}——
 * 这样读这个 handler 时一眼就能看到它依赖哪些正则。
 */
@Slf4j
@Component
public class ExpressQueryHandler implements IAllMessageHandler {

    /* ==================================================================
     * 本 handler 用到的正则
     * ================================================================== */

    /**
     * 命令 + 单号，一次性整串匹配。
     * <p>
     * 把"命令别名"和"单号格式"合成一条正则，是为了让<b>匹配成功本身就等于单号格式合法</b>：
     * 不再需要先 {@link RegexUtil#command} 取出剩余文本、再拿 {@code [A-Za-z0-9]{8,25}} 校验一遍，
     * 也就没有"命令命中但参数不合格"这个中间态需要回消息提示用户。
     * 代价是命令单独出现（只发"查快递"）、或单号格式明显不对时不再命中，
     * 本 handler 直接让位给后面的 handler，不再回用法提示。
     * <p>
     * 拆解：
     * <ul>
     *     <li>{@code (?:查快递|查询快递|快递查询)} 别名。这三个词互不为前缀，直接交替即可；
     *         若将来新增的别名是其他别名的前缀（{@code 查快递信息} 与 {@code 查快递}），
     *         必须把长的写在前面——Java 的交替是"最左优先"而非"最长优先"。</li>
     *     <li>{@code [\s]*} 命令与单号之间的空白可有可无（{@code 查快递435...} 与
     *         {@code 查快递 435...} 等价）。Java 的 {@code \s} 默认不覆盖 U+3000 全角空格，
     *         所以字符类里额外补了一个 U+3000。</li>
     *     <li>{@code (?<nu>[A-Za-z0-9]{8,25})} 单号：<b>只允许</b>连续的 8~25 位字母或数字，
     *         中间夹空白或符号都不算命中。这里刻意不做"清掉内嵌空格再查"的宽容处理——
     *         宽容会把 {@code 查快递 435470336917036 123} 拼成 {@code 435470336917036123}
     *         拿去查，查不到还让用户以为是快递公司的问题；严格不命中反而能让这类输入静默让位，
     *         不会用一个拼错的单号白跑网络请求。
     *         长度范围覆盖常见纯数字单号，以及 EMS 的 {@code EA123456789CN}、
     *         顺丰京东带字母前缀的形态。</li>
     * </ul>
     * 用 {@link RegexUtil#match} 做整串匹配，所以不写 {@code ^...$}；若改用 {@code contains} 就必须补锚点。
     */
    private static final String QUERY_REGEX =
            "(?:查快递|查询快递|快递查询)[\\s\\u3000]*(?<nu>[A-Za-z0-9]{8,25})";

    /* ==================================================================
     * 展示与模板
     * ================================================================== */

    /** 最多展示的物流节点数 */
    private static final int MAX_SHOW = 20;

    private static final String TEMPLATE_FILE = "express-detail.html";
    private static final String IMAGE_DIR = "express";
    /** 图片宽度，高度随内容自适应 */
    private static final int IMAGE_WIDTH = 640;

    private static final Map<String, String> COMPANY_NAMES = Map.ofEntries(
            Map.entry("zhongtong", "中通快递"),
            Map.entry("yunda", "韵达快递"),
            Map.entry("jd", "京东快递"),
            Map.entry("yuantong", "圆通速递"),
            Map.entry("shunfeng", "顺丰速运"),
            Map.entry("ems", "邮政EMS"),
            Map.entry("jt", "极兔速递"),
            Map.entry("shentong", "申通快递"),
            Map.entry("debang", "德邦快递"),
            Map.entry("youzhengguonei", "邮政快递包裹"),
            Map.entry("baishiwuliu", "百世快运"),
            Map.entry("yousu", "优速物流")
    );

    private final BaiduExpressService expressService;
    private final WebResourceConfig webResourceConfig;

    public ExpressQueryHandler(BaiduExpressService expressService, WebResourceConfig webResourceConfig) {
        this.expressService = expressService;
        this.webResourceConfig = webResourceConfig;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_420.getWeight();
    }

    public static void main(String[] args) {
        MatchResult<RegexMatch> matched = RegexUtil.match(QUERY_REGEX, "查快递 4444454 35", RegexFlag.TRIM);
    }
    @Override
    public String funName() {
        return HandlerWeightEnum.W_420.getName();
    }

    @Override
    public boolean onMessage(Bot bot, Message message) {
        if (!message.isTextOrAtBotMsg()) {
            return false;
        }
        String text = message.getText(-1);
        if (StringUtils.isBlank(text)) {
            return false;
        }

        MatchResult<RegexMatch> matched = RegexUtil.match(QUERY_REGEX, text, RegexFlag.TRIM);
        if (!matched.isMatched()) {
            return false;
        }

        // 正则已保证 nu 组是连续的 8~25 位字母数字，不含空白和符号，直接拿来查
        String nu = matched.getData().group("nu");
        query(bot, message, nu);
        return true;
    }

    private void query(Bot bot, Message message, String nu) {
        try {
            String com = expressService.queryCompany(nu);
            if (StringUtils.isBlank(com)) {
                reply(bot, message, "未识别到该单号所属的快递公司，请检查单号：" + nu);
                return;
            }
            String jumpUrl = expressService.officialQueryUrl(com);
            if (jumpUrl != null) {
                // 顺丰/京东等公司百度不提供物流轨迹，只能跳官网查询
                reply(bot, message, companyName(com) + "暂不支持直接查询，请打开官网查询：\n"
                        + appendTrackingNo(jumpUrl, nu));
                return;
            }
            ExpressDetailResp resp = expressService.queryDetail(nu, com);
            if (resp == null) {
                reply(bot, message, "物流查询失败，请稍后再试");
                return;
            }

            List<ExpressDetailResp.ContextItem> context = resp.getData() == null ? null : resp.getData().getContext();
            if (!"0".equals(resp.getStatus()) || CollectionUtils.isEmpty(context)) {
                reply(bot, message, "快递公司：" + companyName(com) + "\n快递单号：" + nu + "\n"
                        + "暂无物流信息");
                return;
            }
            sendImage(bot, message, nu, com, context);
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.EXPRESS, "查询快递异常 nu:" + nu, e);
            reply(bot, message, "物流查询异常:"+e.getMessage());
        }
    }

    private void sendImage(Bot bot, Message message, String nu, String com, List<ExpressDetailResp.ContextItem> context) {
        try {
            File image = renderImage(nu, com, context);
            String imageUrl = Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)
                    ? "file://" + image.getAbsolutePath()
                    : webResourceConfig.webResourcesImagePath() + "/" + IMAGE_DIR + "/" + image.getName()
                    + "?t=" + System.currentTimeMillis();
            bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                    Collections.singletonList(MessageHolder.instanceImage(imageUrl)));
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.EXPRESS, "快递查询结果转图片失败，降级为合并转发 nu:" + nu, e);
            sendForward(bot, message, nu, com, context);
        }
    }

    private File renderImage(String nu, String com, List<ExpressDetailResp.ContextItem> context) {
        String template = cn.hutool.core.io.FileUtil.readString(
                new File(FileUtil.getTemplateDir() + File.separator + TEMPLATE_FILE),
                StandardCharsets.UTF_8
        );
        String html = HtmlToImageUtils.renderTemplate(template, buildTemplateParams(nu, com, context));

        File dir = FileUtil.mkdirs(FileUtil.getImageDir() + File.separator + IMAGE_DIR);
        File image = new File(dir, "express-" + CommonUtil.uuid() + ".png");
        HtmlToImageUtils.htmlToImage(html, image.getAbsolutePath(), IMAGE_WIDTH);
        if (!image.exists() || image.length() == 0) {
            throw new IllegalStateException("图片未生成：" + image.getAbsolutePath());
        }
        return image;
    }

    private Map<String, Object> buildTemplateParams(String nu, String com, List<ExpressDetailResp.ContextItem> context) {
        int size = Math.min(context.size(), MAX_SHOW);
        List<Map<String, String>> items = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ExpressDetailResp.ContextItem e = context.get(i);
            Map<String, String> item = new HashMap<>(4);
            item.put("cssClass", i == 0 ? "first" : "");
            item.put("time", e.getTime() == null ? "" : DateTimeUtil.dateTimeFormat(e.getTime() * 1000,
                    DateTimeUtil.PatternEnum.yyyyMMddHHmmss));
            item.put("desc", htmlEscape(e.getDesc()));
            items.add(item);
        }

        String note = context.size() > size
                ? "共" + context.size() + "条，仅展示最近" + size + "条 · 数据来源：百度快递"
                : "数据来源：百度快递";

        Map<String, Object> params = new HashMap<>(8);
        params.put("company", htmlEscape(companyName(com)));
        params.put("nu", htmlEscape(nu));
        params.put("count", context.size());
        params.put("items", items);
        params.put("note", htmlEscape(note)
                + " · " + DateTimeUtil.dateTimeFormat(System.currentTimeMillis(), DateTimeUtil.PatternEnum.yyyyMMddHHmmss));
        return params;
    }

    private void sendForward(Bot bot, Message message, String nu, String com, List<ExpressDetailResp.ContextItem> context) {
        List<ForwardMsgItem> items = new ArrayList<>(context.size() + 1);
        items.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                MessageHolder.instanceText("【" + companyName(com) + "】" + nu + "\n共" + context.size() + "条物流信息")));
        for (ExpressDetailResp.ContextItem e : context) {
            StringBuilder stringBuilder = new StringBuilder();
            if (e.getTime() != null) {
                stringBuilder.append(DateTimeUtil.dateTimeFormat(e.getTime() * 1000,
                        DateTimeUtil.PatternEnum.yyyyMMddHHmmss)).append("\n");
            }
            stringBuilder.append(StringUtils.defaultString(e.getDesc()));
            items.add(ForwardMsgItem.instance(message.getSelfId(), bot.getBotName(),
                    MessageHolder.instanceText(stringBuilder.toString())));
        }
        bot.sendForwardMessage(message.getUserId(), message.getGroupId(), message.getMessageType(), items);
    }

    private String companyName(String com) {
        return COMPANY_NAMES.getOrDefault(StringUtils.lowerCase(com), com);
    }

    private String htmlEscape(String text) {
        return StringUtils.isNotBlank(text) ? Entities.escape(text) : "";
    }

    /**
     * 官网查询地址拼单号：
     * 末尾是 = 或以smartapps小程序地址结尾的直接拼；否则用 / 连接，url已带 / 时不重复添加（与百度卡片一致）
     */
    private static String appendTrackingNo(String url, String nu) {
        if (url.contains("smartapps") || url.endsWith("=")) {
            return url + nu;
        }
        return url.endsWith("/") ? url + nu : url + "/" + nu;
    }

    private void reply(Bot bot, Message message, String text) {
        bot.sendMessage(message.getUserId(), message.getGroupId(), message.getMessageType(),
                MessageHolder.instanceText(text));
    }
}
