package com.haruhi.botserver.features.chatsummary.service;

import com.alibaba.fastjson.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekChatResponse;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekClient;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekMessage;
import com.haruhi.botserver.features.ai.client.deepseek.DeepSeekUsage;
import com.haruhi.botserver.features.chatrecord.persistence.entity.ChatRecordGroup;
import com.haruhi.botserver.features.chatrecord.service.ChatRecordService;
import com.haruhi.botserver.features.chatsummary.model.ChatSummaryContent;
import com.haruhi.botserver.features.chatsummary.model.ChatSummarySpeaker;
import com.haruhi.botserver.features.chatsummary.persistence.entity.ChatSummarySqlite;
import com.haruhi.botserver.features.chatsummary.persistence.mapper.ChatSummarySqliteMapper;
import com.haruhi.botserver.features.chatsummary.support.ChatSummaryMessageNormalizer;
import com.haruhi.botserver.features.chatsummary.support.ChatSummaryParser;
import com.haruhi.botserver.features.chatsummary.support.ChatSummaryPrompt;
import com.haruhi.botserver.features.contacts.persistence.entity.GroupInfoSqlite;
import com.haruhi.botserver.features.contacts.service.GroupInfoSqliteService;
import com.haruhi.botserver.infrastructure.image.HtmlToImageUtils;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.ImageUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.nodes.Entities;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 群聊昨日总结：查询 T-1 全量聊天记录 → 调用 DeepSeek → 校验 → SQLite 缓存 → 渲染图片发送。
 */
@Service
@Slf4j
public class ChatSummaryService {

    /**
     * 总结任务固定采样温度；传入非空温度时 DeepSeekClient 会同时关闭思考模式。
     */
    private static final double SUMMARY_TEMPERATURE = 1.1;
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATE_KEY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String TEMPLATE_FILE = "chat-summary.html";
    private static final int IMAGE_WIDTH = 720;

    private final ChatRecordService chatRecordService;
    private final GroupInfoSqliteService groupInfoSqliteService;
    private final DeepSeekClient deepSeekClient;
    private final ChatSummarySqliteMapper summaryMapper;
    private final WebResourceConfig webResourceConfig;

    public ChatSummaryService(ChatRecordService chatRecordService,
                              GroupInfoSqliteService groupInfoSqliteService,
                              DeepSeekClient deepSeekClient,
                              ChatSummarySqliteMapper summaryMapper,
                              WebResourceConfig webResourceConfig) {
        this.chatRecordService = chatRecordService;
        this.groupInfoSqliteService = groupInfoSqliteService;
        this.deepSeekClient = deepSeekClient;
        this.summaryMapper = summaryMapper;
        this.webResourceConfig = webResourceConfig;
    }

    public void summarizeAndSend(Bot bot, Message message, LocalDate summaryDate) {
        if (bot == null || message == null || message.getSelfId() == null
                || message.getGroupId() == null || summaryDate == null) {
            return;
        }
        long selfId = message.getSelfId();
        long groupId = message.getGroupId();
        String dateStr = summaryDate.format(DATE_FORMAT);
        try {
            ChatSummarySqlite cached = findCached(selfId, groupId, dateStr);
            if (cached != null) {
                ChatSummaryContent cachedContent = parseStoredContent(cached);
                if (cachedContent != null) {
                    sendContentImage(bot, groupId, selfId, summaryDate, cachedContent, cached);
                    return;
                }
                log.warn("聊天总结缓存内容损坏，删除后重新生成 selfId:{} groupId:{} date:{}", selfId, groupId, dateStr);
                try {
                    summaryMapper.deleteById(cached.getId());
                } catch (Exception ignored) {
                    // 删除失败不影响后续重新生成
                }
            }

            String startTime = summaryDate.atStartOfDay().format(TIME_FORMAT);
            String endTime = summaryDate.atTime(23, 59, 59).format(TIME_FORMAT);
            List<ChatRecordGroup> records = chatRecordService.groupMessagesBetween(groupId, selfId, startTime, endTime);
            if (records == null || records.isEmpty()) {
                bot.sendGroupMessage(groupId, MessageHolder.instanceText("昨天本群没人说话，没什么好总结的。"));
                return;
            }

            String groupName = resolveGroupName(selfId, groupId);
            PreparedData prepared = prepareData(records, selfId, groupName);
            if (prepared.transcriptLines().isEmpty()) {
                bot.sendGroupMessage(groupId, MessageHolder.instanceText("昨天本群没有可总结的聊天内容。"));
                return;
            }

            AiResult aiResult = requestSummary(selfId, groupId, prepared, summaryDate);
            ChatSummaryContent content = aiResult.content();
            content.setGroupName(groupName);
            content.setSummaryDate(dateStr);
            content.setGeneratedAt(DateTimeUtil.dateTimeFormat(new Date(), DateTimeUtil.PatternEnum.yyyyMMddHHmm));

            ChatSummarySqlite entity = new ChatSummarySqlite();
            entity.setSelfId(selfId);
            entity.setGroupId(groupId);
            entity.setSummaryDate(dateStr);
            entity.setTitle(content.getTitle());
            entity.setVerdict(content.getVerdict());
            entity.setContentJson(JSON.toJSONString(content));
            entity.setMessageCount(prepared.stats().getTotal());
            entity.setActiveUsers(prepared.stats().getActiveUsers());
            entity.setModel(aiResult.model());
            entity.setPromptTokens(aiResult.promptTokens());
            entity.setCompletionTokens(aiResult.completionTokens());

            ChatSummarySqlite saved = saveSummary(entity);
            if (saved != entity) {
                ChatSummaryContent existingContent = parseStoredContent(saved);
                if (existingContent != null) {
                    DbLog.info(BusinessModuleEnum.CHAT_SUMMARY,
                            "聊天总结记录已存在，复用缓存 selfId:{} groupId:{} date:{}", selfId, groupId, dateStr);
                    sendContentImage(bot, groupId, selfId, summaryDate, existingContent, saved);
                    return;
                }
            }

            DbLog.info(BusinessModuleEnum.CHAT_SUMMARY,
                    "聊天总结生成成功 selfId:{} groupId:{} date:{} messages:{} activeUsers:{} model:{} promptTokens:{} completionTokens:{}",
                    selfId, groupId, dateStr, prepared.stats().getTotal(), prepared.stats().getActiveUsers(),
                    aiResult.model(), aiResult.promptTokens(), aiResult.completionTokens());
            sendContentImage(bot, groupId, selfId, summaryDate, content, saved);
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.CHAT_SUMMARY,
                    "生成聊天总结失败 selfId:" + selfId + " groupId:" + groupId + " date:" + dateStr, e);
            sendFailure(bot, groupId);
        }
    }

    private AiResult requestSummary(long selfId, long groupId, PreparedData data, LocalDate summaryDate) {
        String userInput = ChatSummaryPrompt.buildUserMessage(data.groupName(), summaryDate, weekdayOf(summaryDate),
                data.stats(), data.speakers(), data.transcriptLines());
        List<DeepSeekMessage> messages = new ArrayList<>();
        messages.add(DeepSeekMessage.system(ChatSummaryPrompt.SYSTEM_PROMPT));
        messages.add(DeepSeekMessage.user(userInput));
        String userKey = DeepSeekClient.hashUserKey("chat-summary:" + selfId + ":" + groupId);

        DeepSeekChatResponse first = deepSeekClient.chatWithoutMaxTokens(messages, userKey, SUMMARY_TEMPERATURE);
        String firstRaw = first == null ? null : first.getContent();
        int promptTokens = promptTokens(first);
        int completionTokens = completionTokens(first);
        String model = first == null ? null : first.getModel();
        try {
            ChatSummaryContent content = ChatSummaryParser.parse(firstRaw, data.speakers(),
                    data.messagesByUser(), data.stats());
            return new AiResult(content, model, promptTokens, completionTokens);
        } catch (Exception firstError) {
            DbLog.warn(BusinessModuleEnum.CHAT_SUMMARY,
                    "聊天总结首次输出解析失败，尝试修复重试 selfId:{} groupId:{} reason:{}",
                    selfId, groupId, firstError.getMessage());
        }

        messages.add(DeepSeekMessage.assistant(firstRaw == null ? "" : firstRaw));
        messages.add(DeepSeekMessage.user(ChatSummaryPrompt.REPAIR_PROMPT));
        DeepSeekChatResponse second = deepSeekClient.chatWithoutMaxTokens(messages, userKey, SUMMARY_TEMPERATURE);
        int totalPrompt = promptTokens + promptTokens(second);
        int totalCompletion = completionTokens + completionTokens(second);
        String secondModel = second == null ? model : second.getModel();
        ChatSummaryContent content = ChatSummaryParser.parse(second == null ? null : second.getContent(),
                data.speakers(), data.messagesByUser(), data.stats());
        return new AiResult(content, secondModel, totalPrompt, totalCompletion);
    }

    private PreparedData prepareData(List<ChatRecordGroup> records, long selfId, String groupName) {
        Map<Long, SpeakerAcc> accMap = new LinkedHashMap<>();
        List<RawLine> rawLines = new ArrayList<>();
        int[] hourly = new int[24];

        for (ChatRecordGroup record : records) {
            if (record == null || record.getUserId() == null) {
                continue;
            }
            SpeakerAcc acc = accMap.computeIfAbsent(record.getUserId(), ignored -> new SpeakerAcc());
            acc.count++;
            String card = cleanLine(record.getCard());
            String nickname = cleanLine(record.getNickname());
            String name = StringUtils.isNotBlank(card) ? card : nickname;
            if (StringUtils.isNotBlank(name)) {
                acc.name = name;
            }

            String time = StringUtils.defaultString(record.getTime());
            String timeLabel = "??:??";
            int hour = -1;
            if (time.length() >= 16) {
                timeLabel = time.substring(11, 16);
                try {
                    hour = Integer.parseInt(time.substring(11, 13));
                } catch (Exception ignored) {
                    hour = -1;
                }
            }
            if (hour >= 0 && hour < 24) {
                hourly[hour]++;
            }

            String normalized = ChatSummaryMessageNormalizer.normalize(record.getContent(), selfId);
            if (StringUtils.isNotBlank(normalized)) {
                acc.messages.add(normalized);
                rawLines.add(new RawLine(record.getUserId(), timeLabel, normalized));
            }
        }

        List<ChatSummarySpeaker> speakers = new ArrayList<>();
        Map<Long, ChatSummarySpeaker> speakerByUser = new HashMap<>();
        Map<Long, List<String>> messagesByUser = new HashMap<>();
        Set<String> usedNames = new HashSet<>();
        int seq = 1;
        int uidIndex = 1;
        for (Map.Entry<Long, SpeakerAcc> entry : accMap.entrySet()) {
            SpeakerAcc acc = entry.getValue();
            String baseName = StringUtils.isNotBlank(acc.name) ? cleanLine(acc.name) : "群友" + seq;
            baseName = limit(baseName, 30);
            String name = baseName;
            int dup = 2;
            while (!usedNames.add(name)) {
                name = baseName + "#" + dup++;
            }
            ChatSummarySpeaker speaker = new ChatSummarySpeaker("U" + uidIndex++, entry.getKey(), name, acc.count);
            speakers.add(speaker);
            speakerByUser.put(entry.getKey(), speaker);
            messagesByUser.put(entry.getKey(), acc.messages);
            seq++;
        }

        List<String> transcript = new ArrayList<>(rawLines.size());
        for (RawLine line : rawLines) {
            ChatSummarySpeaker speaker = speakerByUser.get(line.userId());
            if (speaker == null) {
                continue;
            }
            transcript.add("[" + line.timeLabel() + "] " + speaker.uid() + ": " + line.text());
        }

        ChatSummaryContent.SummaryStats stats = buildStats(records.size(), accMap.size(), speakers, hourly);
        return new PreparedData(groupName, stats, speakers, messagesByUser, transcript);
    }

    private ChatSummaryContent.SummaryStats buildStats(int total, int activeUsers,
                                                       List<ChatSummarySpeaker> speakers, int[] hourly) {
        ChatSummaryContent.SummaryStats stats = new ChatSummaryContent.SummaryStats();
        stats.setTotal(total);
        stats.setActiveUsers(activeUsers);

        ChatSummaryContent.MemberRef topSpeaker = null;
        int maxUserCount = -1;
        for (ChatSummarySpeaker speaker : speakers) {
            if (speaker.messageCount() > maxUserCount) {
                maxUserCount = speaker.messageCount();
                topSpeaker = new ChatSummaryContent.MemberRef();
                topSpeaker.setUserId(speaker.userId());
                topSpeaker.setName(speaker.name());
            }
        }
        stats.setTopSpeaker(topSpeaker);

        int maxHourCount = 0;
        int peakHourIndex = -1;
        for (int h = 0; h < 24; h++) {
            if (hourly[h] > maxHourCount) {
                maxHourCount = hourly[h];
                peakHourIndex = h;
            }
        }
        if (maxHourCount > 0 && peakHourIndex >= 0) {
            int endHour = peakHourIndex == 23 ? 24 : peakHourIndex + 1;
            stats.setPeakHour(String.format("%02d:00-%02d:00", peakHourIndex, endHour));
        } else {
            stats.setPeakHour("—");
        }

        List<ChatSummaryContent.HourBar> bars = new ArrayList<>(24);
        for (int h = 0; h < 24; h++) {
            ChatSummaryContent.HourBar bar = new ChatSummaryContent.HourBar();
            bar.setHour(h);
            bar.setCount(hourly[h]);
            bar.setPeak(maxHourCount > 0 && h == peakHourIndex);
            bar.setHeightPercent(hourly[h] <= 0 ? 0 : Math.max(6, Math.round(hourly[h] * 100f / maxHourCount)));
            bars.add(bar);
        }
        stats.setHourly(bars);
        return stats;
    }

    private void sendContentImage(Bot bot, long groupId, long selfId, LocalDate summaryDate,
                                  ChatSummaryContent content, ChatSummarySqlite entity) {
        File image = resolveImageFile(selfId, groupId, summaryDate);
        boolean exists = image.exists() && image.length() > 0;
        if (!exists) {
            try {
                renderImage(content, selfId, groupId, summaryDate, image);
                exists = image.exists() && image.length() > 0;
            } catch (Exception e) {
                DbLog.error(BusinessModuleEnum.CHAT_SUMMARY,
                        "渲染聊天总结图片失败 selfId:{} groupId:{}", selfId, groupId, e);
            }
        }
        if (!exists) {
            sendTextFallback(bot, groupId, content);
            return;
        }
        if (entity != null && entity.getId() != null && !Objects.equals(entity.getImageFile(), image.getName())) {
            try {
                ChatSummarySqlite update = new ChatSummarySqlite();
                update.setId(entity.getId());
                update.setImageFile(image.getName());
                summaryMapper.updateById(update);
                entity.setImageFile(image.getName());
            } catch (Exception e) {
                log.warn("更新聊天总结图片文件名失败 id:{}", entity.getId(), e);
            }
        }
        sendImage(bot, groupId, image);
    }

    private void renderImage(ChatSummaryContent content, long selfId, long groupId,
                             LocalDate summaryDate, File target) throws Exception {
        String template = cn.hutool.core.io.FileUtil.readString(
                new File(FileUtil.getTemplateDir() + File.separator + TEMPLATE_FILE),
                StandardCharsets.UTF_8
        );
        String html = HtmlToImageUtils.renderTemplate(template, buildTemplateParams(content, groupId, summaryDate));
        File dir = FileUtil.mkdirs(FileUtil.getChatSummaryDir());
        File temp = new File(dir, "chat-summary-" + selfId + "-" + groupId + "-"
                + summaryDate.format(DATE_KEY_FORMAT) + "-" + UUID.randomUUID().toString().replace("-", "") + ".png");
        try {
            HtmlToImageUtils.htmlToImage(html, temp.getAbsolutePath(), IMAGE_WIDTH);
            if (!temp.exists() || temp.length() == 0) {
                throw new IllegalStateException("聊天总结图片未生成：" + temp.getAbsolutePath());
            }
            Path source = temp.toPath();
            Path destination = target.toPath();
            try {
                Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp.toPath());
        }
    }

    private Map<String, Object> buildTemplateParams(ChatSummaryContent content, long groupId, LocalDate fallbackDate) {
        Map<String, Object> params = new HashMap<>();
        String rawGroupName = StringUtils.defaultIfBlank(content.getGroupName(), "本群");
        String summaryDate = StringUtils.defaultIfBlank(content.getSummaryDate(), fallbackDate.format(DATE_FORMAT));
        LocalDate parsedDate = parseDate(summaryDate);

        params.put("groupName", escapeHtml(rawGroupName));
        params.put("groupInitial", initial(rawGroupName));
        params.put("groupAvatar", ImageUtil.getGroupAvatarUrl(groupId, false));
        params.put("dateLabel", escapeHtml(summaryDate));
        params.put("weekday", parsedDate == null ? "" : weekdayOf(parsedDate));
        params.put("generatedAt", escapeHtml(content.getGeneratedAt()));
        params.put("title", escapeHtml(content.getTitle()));
        params.put("verdict", escapeHtml(content.getVerdict()));

        ChatSummaryContent.SummaryStats stats = content.getStats() == null
                ? new ChatSummaryContent.SummaryStats() : content.getStats();
        params.put("total", stats.getTotal());
        params.put("activeUsers", stats.getActiveUsers());
        params.put("peakHour", escapeHtml(StringUtils.defaultIfBlank(stats.getPeakHour(), "—")));
        ChatSummaryContent.MemberRef top = stats.getTopSpeaker();
        boolean hasTopSpeaker = top != null && top.getUserId() != null;
        params.put("hasTopSpeaker", hasTopSpeaker);
        if (hasTopSpeaker) {
            params.put("topSpeakerName", escapeHtml(top.getName()));
            params.put("topSpeakerAvatar", ImageUtil.getAvatarUrl(top.getUserId(), false));
            params.put("topSpeakerInitial", initial(top.getName()));
        }
        params.put("hourBars", hourBarParams(stats.getHourly()));

        List<Map<String, Object>> topics = new ArrayList<>();
        int index = 1;
        for (ChatSummaryContent.Topic topic : safeList(content.getTopics())) {
            if (topic == null) {
                continue;
            }
            Map<String, Object> item = new HashMap<>();
            item.put("index", String.format("%02d", index++));
            item.put("title", escapeHtml(topic.getTitle()));
            item.put("summary", escapeHtml(topic.getSummary()));
            List<Map<String, Object>> members = new ArrayList<>();
            for (ChatSummaryContent.MemberRef member : safeList(topic.getMembers())) {
                if (member == null || member.getUserId() == null) {
                    continue;
                }
                members.add(memberParams(member));
            }
            item.put("members", members);
            item.put("hasMembers", !members.isEmpty());
            topics.add(item);
        }
        params.put("topics", topics);
        params.put("hasTopics", !topics.isEmpty());

        List<Map<String, Object>> moments = new ArrayList<>();
        for (ChatSummaryContent.Moment moment : safeList(content.getMoments())) {
            if (moment == null || moment.getUserId() == null) {
                continue;
            }
            Map<String, Object> item = new HashMap<>();
            item.put("name", escapeHtml(moment.getName()));
            item.put("avatar", ImageUtil.getAvatarUrl(moment.getUserId(), false));
            item.put("initial", initial(moment.getName()));
            item.put("quote", escapeHtml(moment.getQuote()));
            String comment = escapeHtml(moment.getComment());
            item.put("comment", comment);
            item.put("hasComment", StringUtils.isNotBlank(comment));
            moments.add(item);
        }
        params.put("moments", moments);
        params.put("hasMoments", !moments.isEmpty());

        List<Map<String, Object>> people = new ArrayList<>();
        for (ChatSummaryContent.Person person : safeList(content.getPeople())) {
            if (person == null || person.getUserId() == null) {
                continue;
            }
            Map<String, Object> item = new HashMap<>();
            item.put("name", escapeHtml(person.getName()));
            item.put("avatar", ImageUtil.getAvatarUrl(person.getUserId(), false));
            item.put("initial", initial(person.getName()));
            item.put("label", escapeHtml(person.getLabel()));
            item.put("reason", escapeHtml(person.getReason()));
            people.add(item);
        }
        params.put("people", people);
        params.put("hasPeople", !people.isEmpty());

        List<String> keywords = new ArrayList<>();
        for (String keyword : safeList(content.getKeywords())) {
            String escaped = escapeHtml(keyword);
            if (StringUtils.isNotBlank(escaped)) {
                keywords.add(escaped);
            }
        }
        params.put("keywords", keywords);
        params.put("hasKeywords", !keywords.isEmpty());
        return params;
    }

    private List<Map<String, Object>> hourBarParams(List<ChatSummaryContent.HourBar> hourly) {
        Map<Integer, ChatSummaryContent.HourBar> map = new HashMap<>();
        if (hourly != null) {
            for (ChatSummaryContent.HourBar bar : hourly) {
                if (bar != null) {
                    map.put(bar.getHour(), bar);
                }
            }
        }
        List<Map<String, Object>> result = new ArrayList<>(24);
        for (int h = 0; h < 24; h++) {
            ChatSummaryContent.HourBar bar = map.get(h);
            Map<String, Object> item = new HashMap<>();
            item.put("hour", String.format("%02d", h));
            item.put("height", bar == null ? 0 : bar.getHeightPercent());
            item.put("count", bar == null ? 0 : bar.getCount());
            item.put("peakClass", bar != null && bar.isPeak() ? "peak" : "");
            result.add(item);
        }
        return result;
    }

    private Map<String, Object> memberParams(ChatSummaryContent.MemberRef member) {
        Map<String, Object> item = new HashMap<>();
        item.put("name", escapeHtml(member.getName()));
        item.put("avatar", ImageUtil.getAvatarUrl(member.getUserId(), false));
        item.put("initial", initial(member.getName()));
        return item;
    }

    private void sendImage(Bot bot, long groupId, File image) {
        String url = Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)
                ? "file://" + image.getAbsolutePath()
                : webResourceConfig.webResourcesImagePath() + "/" + FileUtil.DIR_IMAGE_CHAT_SUMMARY
                + "/" + image.getName() + "?t=" + image.lastModified();
        bot.sendGroupMessage(groupId, Collections.singletonList(MessageHolder.instanceImage(url)));
    }

    private void sendTextFallback(Bot bot, long groupId, ChatSummaryContent content) {
        StringBuilder sb = new StringBuilder();
        sb.append("【").append(StringUtils.defaultString(content.getTitle())).append("】\n");
        sb.append(StringUtils.defaultString(content.getVerdict()));
        if (content.getTopics() != null && !content.getTopics().isEmpty()) {
            sb.append("\n");
            for (ChatSummaryContent.Topic topic : content.getTopics()) {
                if (topic == null) {
                    continue;
                }
                sb.append("\n· ").append(StringUtils.defaultString(topic.getTitle()))
                        .append("：").append(StringUtils.defaultString(topic.getSummary()));
            }
        }
        sb.append("\n\n（图片生成失败，先发文字版；再次发送命令可只重新出图，不会重复调用 AI）");
        bot.sendGroupMessage(groupId, MessageHolder.instanceText(sb.toString()));
    }

    private void sendFailure(Bot bot, long groupId) {
        try {
            bot.sendGroupMessage(groupId, MessageHolder.instanceText("聊天总结生成失败了，请稍后再试。"));
        } catch (Exception e) {
            log.warn("发送聊天总结失败提示异常 groupId:{}", groupId, e);
        }
    }

    private File resolveImageFile(long selfId, long groupId, LocalDate summaryDate) {
        File dir = FileUtil.mkdirs(FileUtil.getChatSummaryDir());
        return new File(dir, "chat-summary-" + selfId + "-" + groupId + "-"
                + summaryDate.format(DATE_KEY_FORMAT) + ".png");
    }

    private ChatSummarySqlite findCached(long selfId, long groupId, String dateStr) {
        try {
            return summaryMapper.selectOne(new LambdaQueryWrapper<ChatSummarySqlite>()
                    .eq(ChatSummarySqlite::getSelfId, selfId)
                    .eq(ChatSummarySqlite::getGroupId, groupId)
                    .eq(ChatSummarySqlite::getSummaryDate, dateStr)
                    .last("limit 1"));
        } catch (Exception e) {
            log.warn("查询聊天总结缓存失败 selfId:{} groupId:{} date:{}", selfId, groupId, dateStr, e);
            return null;
        }
    }

    private ChatSummarySqlite saveSummary(ChatSummarySqlite entity) {
        try {
            summaryMapper.insert(entity);
            return entity;
        } catch (Exception e) {
            ChatSummarySqlite existing = findCached(entity.getSelfId(), entity.getGroupId(), entity.getSummaryDate());
            if (existing != null) {
                log.info("聊天总结唯一键冲突，复用已有记录 selfId:{} groupId:{} date:{}",
                        entity.getSelfId(), entity.getGroupId(), entity.getSummaryDate());
                return existing;
            }
            throw e;
        }
    }

    private ChatSummaryContent parseStoredContent(ChatSummarySqlite entity) {
        if (entity == null || StringUtils.isBlank(entity.getContentJson())) {
            return null;
        }
        try {
            ChatSummaryContent content = JSON.parseObject(entity.getContentJson(), ChatSummaryContent.class);
            if (content == null || StringUtils.isBlank(content.getTitle()) || StringUtils.isBlank(content.getVerdict())) {
                return null;
            }
            if (StringUtils.isBlank(content.getSummaryDate())) {
                content.setSummaryDate(entity.getSummaryDate());
            }
            return content;
        } catch (Exception e) {
            log.warn("解析聊天总结缓存 JSON 失败 id:{}", entity.getId(), e);
            return null;
        }
    }

    private String resolveGroupName(long selfId, long groupId) {
        try {
            List<GroupInfoSqlite> list = groupInfoSqliteService.list(new LambdaQueryWrapper<GroupInfoSqlite>()
                    .eq(GroupInfoSqlite::getSelfId, selfId)
                    .eq(GroupInfoSqlite::getGroupId, groupId)
                    .orderByDesc(GroupInfoSqlite::getId)
                    .last("limit 1"));
            if (list != null && !list.isEmpty()) {
                String name = cleanLine(list.get(0).getGroupName());
                if (StringUtils.isNotBlank(name)) {
                    return limit(name, 40);
                }
            }
        } catch (Exception e) {
            log.warn("查询群名失败 selfId:{} groupId:{}", selfId, groupId, e);
        }
        return "本群";
    }

    private static int promptTokens(DeepSeekChatResponse response) {
        if (response == null || response.getUsage() == null) {
            return 0;
        }
        DeepSeekUsage usage = response.getUsage();
        return Math.max(0, usage.getPromptTokens());
    }

    private static int completionTokens(DeepSeekChatResponse response) {
        if (response == null || response.getUsage() == null) {
            return 0;
        }
        DeepSeekUsage usage = response.getUsage();
        return Math.max(0, usage.getCompletionTokens());
    }

    private static LocalDate parseDate(String dateStr) {
        if (StringUtils.isBlank(dateStr)) {
            return null;
        }
        try {
            return LocalDate.parse(dateStr.trim(), DATE_FORMAT);
        } catch (Exception e) {
            return null;
        }
    }

    private static String weekdayOf(LocalDate date) {
        if (date == null) {
            return "";
        }
        return switch (date.getDayOfWeek()) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    private static String cleanLine(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", " ").trim();
    }

    private static String limit(String text, int max) {
        if (text == null) {
            return "";
        }
        if (text.codePointCount(0, text.length()) <= max) {
            return text;
        }
        int end = text.offsetByCodePoints(0, max);
        return text.substring(0, end);
    }

    private static String escapeHtml(String text) {
        return StringUtils.isBlank(text) ? "" : Entities.escape(text);
    }

    private static String initial(String name) {
        String text = cleanLine(name);
        if (text.isEmpty()) {
            return "群";
        }
        int end = text.offsetByCodePoints(0, 1);
        return escapeHtml(text.substring(0, end).toUpperCase());
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? Collections.emptyList() : list;
    }

    private record PreparedData(String groupName,
                                ChatSummaryContent.SummaryStats stats,
                                List<ChatSummarySpeaker> speakers,
                                Map<Long, List<String>> messagesByUser,
                                List<String> transcriptLines) {
    }

    private record RawLine(long userId, String timeLabel, String text) {
    }

    private record AiResult(ChatSummaryContent content, String model, int promptTokens, int completionTokens) {
    }

    private static class SpeakerAcc {
        private String name;
        private int count;
        private final List<String> messages = new ArrayList<>();
    }
}
