package com.haruhi.botserver.features.ai.handler;

import com.haruhi.botserver.bot.handler.HandlerWeightEnum;
import com.haruhi.botserver.bot.handler.IAllMessageHandler;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekBalanceResponse;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekClient;
import com.haruhi.botserver.features.ai.model.AiSessionKey;
import com.haruhi.botserver.features.ai.model.AiSessionState;
import com.haruhi.botserver.features.ai.service.AiSessionService;
import com.haruhi.botserver.features.ai.support.prompt.RoleCardService;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.annotation.SuperuserAuthentication;
import com.haruhi.botserver.shared.util.ArgSpec;
import com.haruhi.botserver.shared.util.CommandSpec;
import com.haruhi.botserver.shared.util.CommandUtil;
import com.haruhi.botserver.shared.util.MatchResult;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * ds 控制命令（W_870）。所有命令仅超级管理员可用；未知命令返回 false。
 */
@Component
@Slf4j
public class DeepSeekCommandHandler implements IAllMessageHandler {

    private final AiSessionService sessionService;
    private final RoleCardService roleCardService;
    private final DeepSeekClient deepSeekClient;

    public DeepSeekCommandHandler(AiSessionService sessionService,
                                  RoleCardService roleCardService,
                                  DeepSeekClient deepSeekClient) {
        this.sessionService = sessionService;
        this.roleCardService = roleCardService;
        this.deepSeekClient = deepSeekClient;
    }

    @Override
    public int weight() {
        return HandlerWeightEnum.W_870.getWeight();
    }

    @Override
    public String funName() {
        return HandlerWeightEnum.W_870.getName();
    }

    /**
     * ds 命令格式：{@code ds [子命令] [参数]}。
     * <p>
     * 子命令交给 {@code arg(0)} 声明式校验：{@code alpha} 挡掉中文与符号，
     * {@code mustOneOf} 挡住拼错的子命令，两条规则同时生效，不成立就整条命令 {@code fail}，
     * handler 里不用再维护一份子命令白名单。
     * <p>
     * {@code argCountBetween(1, 2)}：至少 1 个参数才算命中——裸 {@code ds} 不算匹配成功，
     * 用法提示只由 {@code ds help} 触发；2 个参数给 {@code ds role 名称} 用。
     * 3 个及以上直接不成立，角色名带空格会被切成 3 段而拦下，
     * 这是刻意的：宁可拒绝，也不要拿半截名字去查角色卡。
     * <p>
     * 注意别写成 {@code argCountAny(0, 2)}，那是"0 个或 2 个"，{@code ds help} 会被误杀。
     */
    private static final CommandSpec DS = CommandSpec.aliases("ds")
            .argCountBetween(1, 2)
            .arg(0, ArgSpec.alpha().mustOneOf("help", "reset", "status", "on", "off", "role"))
            .usage("ds help | ds reset | ds status | ds on | ds off | ds role 名称");

    /**
     * 前置准入条件：纯判定，无副作用，供分发器在防抖之前调用
     */
    @Override
    public boolean support(Message message) {
        return message.isTextOrAtBotMsg();
    }

    /**
     * 权限由 {@link SuperuserAuthentication} 统一校验：非超级管理员在 AOP 层直接返回 false，
     * 不会进入本方法；这里只负责命令解析。
     */
    @Override
    @SuperuserAuthentication
    public boolean onMessage(Bot bot, Message message) {
        MatchResult<List<String>> match = CommandUtil.matchCommand(message.getText(-1), DS);
        if (!match.isMatched()) {
            // 不是 ds 命令，或子命令/参数数量对不上：静默让位给后面的 handler。
            // 群里「ds 这个模型好用吗」得能落到 AI 聊天，这里不能回错误提示。
            return false;
        }
        String sub = match.getArg(0, "").toLowerCase(Locale.ROOT);
        String arg = match.getArg(1, "");

        switch (sub) {
            case "help" -> {
                reply(bot, message, helpText());
                return true;
            }
            case "reset" -> {
                sessionService.reset(sessionService.load(AiSessionKey.of(message)));
                reply(bot, message, "已重置当前会话。");
                return true;
            }
            case "status" -> {
                AiSessionKey key = AiSessionKey.of(message);
                reply(bot, message, statusText(key, sessionService.load(key)));
                return true;
            }
            case "on" -> {
                sessionService.updateStatus(sessionService.load(AiSessionKey.of(message)), "active");
                reply(bot, message, "已恢复当前会话。");
                return true;
            }
            case "off" -> {
                sessionService.updateStatus(sessionService.load(AiSessionKey.of(message)), "paused");
                reply(bot, message, "已暂停当前会话；新消息不会排队。");
                return true;
            }
            case "role" -> {
                return switchRole(bot, message, arg);
            }
            default -> {
                // oneOf 已挡掉未知子命令，这里只是兜底
                log.debug("未知 ds 子命令，跳过：{}", sub);
                return false;
            }
        }
    }

    /**
     * {@code ds role [list|名称]}：名称为空或 {@code list} 时只列清单，不做切换。
     * <p>
     * 先查角色卡再取会话状态：角色不存在时没必要建一个 {@link AiSessionState}。
     */
    private boolean switchRole(Bot bot, Message message, String name) {
        if (name.isEmpty() || "list".equalsIgnoreCase(name)) {
            reply(bot, message, "可用角色：\n" + String.join("\n", roleCardService.listRoleNames()));
            return true;
        }
        RoleCardService.RoleCard card = roleCardService.load(name);
        if (card == null) {
            reply(bot, message, "角色不存在：" + name + "\n可用角色：\n"
                    + String.join("\n", roleCardService.listRoleNames()));
            return true;
        }
        sessionService.updateRole(sessionService.load(AiSessionKey.of(message)), card.name());
        reply(bot, message, "已切换角色：" + card.name());
        return true;
    }

    private String helpText() {
        return """
                ds help       查看命令
                ds reset      清空当前会话历史
                ds status     查看会话/角色/token/余额
                ds role list  列出角色卡
                ds role 名称  切换当前会话角色
                ds on / off   恢复 / 暂停当前会话
                """.trim();
    }

    private String statusText(AiSessionKey key, AiSessionState state) {
        StringBuilder sb = new StringBuilder();
        sb.append("会话：").append(key.group() ? "群 " + key.targetId() : "私聊 " + key.targetId()).append('\n');
        sb.append("角色：").append(StringUtils.defaultIfBlank(state.roleName(), "全局默认")).append('\n');
        sb.append("状态：").append(state.paused() ? "paused" : "active").append('\n');
        sb.append("历史：").append(state.getHistory().size()).append(" 条\n");
        sb.append("今日 token：").append(sessionService.todayTokens(state)).append('\n');
        String balance;
        try {
            DeepSeekBalanceResponse response = deepSeekClient.getBalance();
            List<String> lines = DeepSeekClient.formatBalance(response);
            balance = lines.isEmpty() ? "无余额信息" : String.join("\n", lines);
            if (!response.isAvailable()) {
                balance = balance + "（不可用）";
            }
        } catch (Exception e) {
            balance = "查询失败";
        }
        sb.append("余额：").append(balance);
        return sb.toString();
    }

    private void reply(Bot bot, Message message, String text) {
        if (message.isGroupMsg()) {
            bot.sendGroupMessage(message.getGroupId(), MessageHolder.instanceText(text));
        } else {
            bot.sendPrivateMessage(message.getUserId(), MessageHolder.instanceText(text));
        }
    }
}
