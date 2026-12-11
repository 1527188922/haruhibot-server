package com.haruhi.botserver.features.reply.controller;

import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.features.reply.model.AtBotModeEnum;
import com.haruhi.botserver.features.reply.model.CustomReplyBatchUpdateReq;
import com.haruhi.botserver.features.reply.model.CustomReplyGroup;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupDetail;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupQueryReq;
import com.haruhi.botserver.features.reply.model.CustomReplyQueryReq;
import com.haruhi.botserver.features.reply.model.CustomReplySaveReq;
import com.haruhi.botserver.features.reply.model.CustomReplyStats;
import com.haruhi.botserver.features.reply.model.CustomReplyTypeEnum;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.features.reply.service.CustomReplySqliteService;
import com.haruhi.botserver.features.reply.support.CustomReplyFileStore;
import com.haruhi.botserver.features.reply.support.CustomReplyFileStore.CleanupResult;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.infrastructure.web.MultipartLimits;
import com.haruhi.botserver.integration.onebot.model.MessageTypeEnum;
import com.haruhi.botserver.shared.model.HttpResp;
import com.haruhi.botserver.shared.util.LockKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

/**
 * 自定义回复管理端
 * <p>
 * 与 bot 端的约定：
 * <ul>
 *     <li>{@code regex} 允许重复，同一个 regex 的多条数据 = 命中后随机取一条回复；</li>
 *     <li>{@code regex} 保存时统一转小写：匹配前消息已经 lower-case 过（见 CustomReplyHandler#onMessage），
 *         正则里的大写字母永远不会命中；</li>
 *     <li>{@code cq_type} 为空等价 text，{@code at_bot_mode} 为空等价 required（兼容老数据）；
 *         取值 required / optional / atAny / forbidden，atAny 表示必须 @ 任意人（@机器人、@别人、@全体，
 *         不含自己），原来的「捏」就是这样一条数据；</li>
 *     <li>{@code deleted} 名不副实：实际是状态开关，0 启用 / 1 禁用，禁用的数据不进缓存、不参与匹配，但列表里照常展示；</li>
 *     <li>新增/修改/删除/启停后都重建一次内存缓存，保存即生效。</li>
 * </ul>
 * 新增/修改是 {@code multipart/form-data}：除 {@code file} 外都是普通表单字段，
 * 媒体类型的文件上传后落盘到程序目录的 {@code customReply/}，库里只存相对路径。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping(SysConstants.CONTEXT_PATH + "/customReply")
public class CustomReplyController {

    private static final int MAX_REGEX_LENGTH = 500;
    private static final int MAX_REPLY_LENGTH = 5000;
    private static final int MAX_PATH_LENGTH = 500;

    /**
     * 批量操作一次最多涉及多少个正则（与服务层的上限保持一致）
     */
    private static final int MAX_BATCH_GROUPS = 500;

    /**
     * 组状态筛选：全部启用 / 部分启用 / 全部禁用
     */
    private static final Set<String> GROUP_STATUS_VALUES = Set.of("all_on", "partial", "all_off");

    /**
     * 分组列表排序方式
     */
    private static final Set<String> GROUP_ORDER_VALUES = Set.of("regex", "replyCount", "recent");

    /**
     * 触发范围：all 表示群聊+私聊（库里存 null）
     */
    private static final Set<String> MESSAGE_TYPE_VALUES = Set.of("all", "group", "private");

    /**
     * 上传文件的表单字段名，前端 FormData 必须用这个名字
     */
    private static final String FILE_PARAM = "file";

    private final CustomReplySqliteService customReplySqliteService;
    private final CustomReplyFileStore fileStore;

    /**
     * 按「回复行」分页查询。
     * <p>
     * 老的管理页用它，返回的 {@code total} 是回复条数、一条正则可能占好几行。
     * 新的管理页改用 {@link #groupSearch}（按正则分组，total 就是正则数），
     * 这里保留是为了回滚和以后做导出，不要在新功能里依赖它。
     */
    @PostMapping("/search")
    public HttpResp<IPage<CustomReplySqlite>> search(@RequestBody CustomReplyQueryReq request) {
        return HttpResp.success(customReplySqliteService.search(request));
    }

    /**
     * 按「正则」分页查询：一条数据就是一个 regex，{@code total} 是正则数。
     * <p>
     * 筛选是组级语义（组内任意一条满足即命中），但返回的 {@code replyCount / enabledCount}
     * 仍是整组真实条数。{@code cqTypes / messageTypes / atBotModes} 是组内出现过的取值集合，
     * {@code mixed=true} 表示组内配置不一致。
     */
    @PostMapping("/groupSearch")
    public HttpResp<IPage<CustomReplyGroup>> groupSearch(@RequestBody CustomReplyGroupQueryReq request) {
        String status = StringUtils.trimToNull(request.getStatus());
        if (status != null && !GROUP_STATUS_VALUES.contains(status)) {
            return HttpResp.fail("组状态只支持 all_on（全部启用）/ partial（部分启用）/ all_off（全部禁用）", null);
        }
        String orderBy = StringUtils.trimToNull(request.getOrderBy());
        if (orderBy != null && !GROUP_ORDER_VALUES.contains(orderBy)) {
            return HttpResp.fail("排序方式只支持 regex / replyCount / recent", null);
        }
        String cqType = StringUtils.trimToNull(request.getCqType());
        if (cqType != null) {
            // 校验顺便归一大小写：库里存的是枚举名（小写），前端传 TEXT 也要能匹配到
            CustomReplyTypeEnum replyType = CustomReplyTypeEnum.parse(cqType);
            if (replyType == null) {
                return HttpResp.fail("消息类型只支持 " + CustomReplyTypeEnum.names(), null);
            }
            cqType = replyType.name();
        }
        String messageType = StringUtils.trimToNull(request.getMessageType());
        if (messageType != null) {
            messageType = messageType.toLowerCase();
            if (!MESSAGE_TYPE_VALUES.contains(messageType)) {
                return HttpResp.fail("触发范围只支持 all（群聊+私聊）/ group / private", null);
            }
        }
        String atBotMode = StringUtils.trimToNull(request.getAtBotMode());
        if (atBotMode != null) {
            // 归一成枚举名，前端传 ATANY 也能匹配到库里的 atAny
            atBotMode = AtBotModeEnum.canonical(atBotMode);
            if (atBotMode == null) {
                return HttpResp.fail("触发@模式不合法", null);
            }
        }

        request.setStatus(status);
        request.setOrderBy(orderBy);
        request.setCqType(cqType);
        request.setMessageType(messageType);
        request.setAtBotMode(atBotMode);
        return HttpResp.success(customReplySqliteService.searchGroups(request));
    }

    /**
     * 某个正则下的全部回复（含禁用），给右侧明细面板用。
     * <p>
     * 请求体：{@code {"regex":"^你好$"}}
     */
    @PostMapping("/groupDetail")
    public HttpResp<CustomReplyGroupDetail> groupDetail(@RequestBody CustomReplySqlite request) {
        String regex = StringUtils.trimToNull(request.getRegex());
        if (regex == null) {
            return HttpResp.fail("缺少参数：regex", null);
        }
        return HttpResp.success(customReplySqliteService.groupDetail(regex));
    }

    /**
     * 顶部统计：正则数 / 回复数 / 启用数 / 全启用组数 / 全禁用组数 / 混合组数
     */
    @PostMapping("/stats")
    public HttpResp<CustomReplyStats> stats() {
        try {
            return HttpResp.success(customReplySqliteService.stats());
        } catch (Exception e) {
            log.error("[webui][/customReply]统计异常", e);
            return HttpResp.fail("统计异常：" + e.getMessage(), null);
        }
    }

    /**
     * 整组批量修改
     * <p>
     * 请求体：{@code {"regexList":["^a$","^b$"],"messageType":"all","atBotMode":"optional","deleted":0,"groupIds":"123,456"}}
     * <ul>
     *     <li>只作用于「触发范围 / @机器人 / 状态 / 指定群」四项，字段为 null 表示该项不修改；</li>
     *     <li>请求模型里没有 reply / cqType / 文件字段，整组修改改不到回复内容；</li>
     *     <li>{@code messageType="all"} 表示设为"群聊+私聊"（落库为 null）；</li>
     *     <li>{@code groupIds="all"} 表示清空群号限制（落库为 null），
     *         其它值按逗号拆分、去重、校验纯数字；</li>
     *     <li>本次把触发范围改成"仅私聊"时，群号会一并清空（私聊用不上群号，
     *         留着只会让列表显示"限定某几个群"却实际不生效）。</li>
     * </ul>
     * 改完只重建一次缓存。
     */
    @PostMapping("/batchUpdate")
    public HttpResp batchUpdate(@RequestBody CustomReplyBatchUpdateReq request) {
        if (CollectionUtils.isEmpty(request.getRegexList())) {
            return HttpResp.fail("缺少参数：regexList", null);
        }
        List<String> regexList = request.getRegexList().stream()
                .map(StringUtils::trimToNull)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .collect(Collectors.toList());
        if (regexList.isEmpty()) {
            return HttpResp.fail("regexList 中没有有效的正则", null);
        }
        if (regexList.size() > MAX_BATCH_GROUPS) {
            return HttpResp.fail("一次最多修改 " + MAX_BATCH_GROUPS + " 个正则", null);
        }
        if (request.isEmpty()) {
            return HttpResp.fail("请至少指定一项要修改的内容（触发范围 / @机器人 / 状态 / 群号）", null);
        }
        String messageType = StringUtils.trimToNull(request.getMessageType());
        if (messageType != null) {
            messageType = messageType.toLowerCase();
            if (!MESSAGE_TYPE_VALUES.contains(messageType)) {
                return HttpResp.fail("触发范围只支持 all（群聊+私聊）/ group / private", null);
            }
        }
        String atBotMode = StringUtils.trimToNull(request.getAtBotMode());
        if (atBotMode != null) {
            // 归一成枚举名再落库（atAny 带大小写，不能简单 toLowerCase）
            atBotMode = AtBotModeEnum.canonical(atBotMode);
            if (atBotMode == null) {
                return HttpResp.fail("触发@模式不合法", null);
            }
        }
        if (request.getDeleted() != null && request.getDeleted() != 0 && request.getDeleted() != 1) {
            return HttpResp.fail("状态只能是 0（启用）或 1（禁用）", null);
        }
        String groupIds;
        String rawGroupIds = StringUtils.trimToNull(request.getGroupIds());
        if (rawGroupIds == null) {
            groupIds = null;
        } else if (CustomReplyBatchUpdateReq.GROUP_IDS_ALL.equalsIgnoreCase(rawGroupIds)) {
            groupIds = CustomReplyBatchUpdateReq.GROUP_IDS_ALL;
        } else {
            Set<String> ids = new LinkedHashSet<>();
            for (String item : rawGroupIds.split(",")) {
                String groupId = item.trim();
                if (groupId.isEmpty()) {
                    continue;
                }
                if (!StringUtils.isNumeric(groupId)) {
                    return HttpResp.fail("群号只能是数字：" + groupId, null);
                }
                ids.add(groupId);
            }
            // 传了但全是逗号/空格：按"清空"处理，避免出现"指定了群却一条都没有"的空值
            groupIds = ids.isEmpty() ? CustomReplyBatchUpdateReq.GROUP_IDS_ALL : String.join(",", ids);
        }
        if (MessageTypeEnum.privat.getType().equals(messageType)
                && groupIds != null && !CustomReplyBatchUpdateReq.GROUP_IDS_ALL.equals(groupIds)) {
            // 仅私聊下群号无意义，直接清掉
            groupIds = CustomReplyBatchUpdateReq.GROUP_IDS_ALL;
        }

        request.setRegexList(regexList);
        request.setMessageType(messageType);
        request.setAtBotMode(atBotMode);
        request.setGroupIds(groupIds);
        try {
            int rows = customReplySqliteService.batchUpdate(request);
            if (rows == 0) {
                return HttpResp.fail("没有数据被修改，分组可能已被删除，请刷新列表", null);
            }
            return HttpResp.success(withCacheTip("修改完成，共影响 " + rows + " 条回复"), rows);
        } catch (Exception e) {
            log.error("[webui][/customReply]整组修改异常：{}", regexList, e);
            return HttpResp.fail("修改异常：" + e.getMessage(), null);
        }
    }

    /**
     * 删除整组：该 regex 下的所有回复
     * <p>
     * 请求体是一个正则数组：{@code ["^a$","^b$"]}
     */
    @PostMapping("/deleteGroups")
    public HttpResp deleteGroups(@RequestBody List<String> request) {
        List<String> regexList = CollectionUtils.isEmpty(request) ? List.of() : request.stream()
                .map(StringUtils::trimToNull)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .collect(Collectors.toList());
        if (regexList.isEmpty()) {
            return HttpResp.fail("缺少参数：要删除的正则", null);
        }
        if (regexList.size() > MAX_BATCH_GROUPS) {
            return HttpResp.fail("一次最多删除 " + MAX_BATCH_GROUPS + " 个正则", null);
        }
        try {
            int rows = customReplySqliteService.deleteGroups(regexList);
            if (rows == 0) {
                return HttpResp.fail("没有数据被删除，分组可能已不存在，请刷新列表", null);
            }
            return HttpResp.success(withCacheTip("删除完成，共删除 " + rows + " 条回复"), rows);
        } catch (Exception e) {
            log.error("[webui][/customReply]删除分组异常：{}", regexList, e);
            return HttpResp.fail("删除异常：" + e.getMessage(), null);
        }
    }

    /**
     * 可上传的类型与允许的扩展名，由后端给（<b>唯一声明处</b>），前端不再自己写一份。
     * <p>
     * 这里刻意不下发"文件最大多少"：体积上限属于部署参数，前端没必要知道，
     * 真超了容器会拒绝，由异常处理器给出中文提示。
     */
    @PostMapping("/types")
    public HttpResp<List<Map<String, Object>>> types() {
        Map<CustomReplyTypeEnum, Set<String>> extensions = fileStore.supportedExtensions();
        List<Map<String, Object>> types = Arrays.stream(CustomReplyTypeEnum.values())
                .map(type -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("value", type.name());
                    item.put("label", type.getDesc());
                    // text 不需要文件，扩展名为空
                    item.put("extensions", extensions.getOrDefault(type, Set.of()));
                    return item;
                })
                .collect(Collectors.toList());
        return HttpResp.success(types);
    }

    /**
     * 新增
     * <p>
     * 表单字段：regex / cqType / reply / relativePath / url / groupIds / messageType / atBotMode，
     * 外加可选文件字段 {@code file}
     */
    @PostMapping(value = "/add", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public HttpResp add(@ModelAttribute CustomReplySaveReq request,
                        @RequestParam(value = FILE_PARAM, required = false) MultipartFile file) {
        request.setId(null);
        return save(request, file, false);
    }

    /**
     * 修改
     * <p>
     * 文件的三种语义：
     * <ul>
     *     <li>不传 {@code file} 且 {@code relativePath} 与库中一致 = 不动文件；</li>
     *     <li>传 {@code file} = 换文件（旧文件不自动删，交给"清理无用文件"）；</li>
     *     <li>不传 {@code file} 且 {@code relativePath} 传空 = 清掉本地文件，改用 {@code url}。</li>
     * </ul>
     */
    @PostMapping(value = "/update", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public HttpResp update(@ModelAttribute CustomReplySaveReq request,
                           @RequestParam(value = FILE_PARAM, required = false) MultipartFile file) {
        if (request.getId() == null) {
            return HttpResp.fail("缺少参数：id", null);
        }
        return save(request, file, true);
    }

    @PostMapping("/deleteBatch")
    public HttpResp deleteBatch(@RequestBody List<CustomReplySqlite> request) {
        if (CollectionUtils.isEmpty(request)) {
            return HttpResp.fail("缺少参数", null);
        }
        List<Long> ids = request.stream()
                .map(CustomReplySqlite::getId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (CollectionUtils.isEmpty(ids)) {
            return HttpResp.fail("无数据", null);
        }
        try {
            customReplySqliteService.removeByIds(ids);
        } catch (Exception e) {
            log.error("[webui][/customReply]删除自定义回复异常：{}", ids, e);
            return HttpResp.fail("删除异常：" + e.getMessage(), null);
        }
        return HttpResp.success(withCacheTip("删除完成"), ids);
    }

    /**
     * 启用 / 禁用（状态开关）
     * <p>
     * 请求体：{@code {"id":1,"deleted":0}}，deleted=0 启用、1 禁用（字段名沿用历史列，
     * 语义已改成启用开关）。禁用只是不参与 bot 匹配，数据仍留在列表里；
     * 只是临时停用用这个接口，彻底不要了走 deleteBatch。
     */
    @PostMapping("/updateStatus")
    public HttpResp updateStatus(@RequestBody CustomReplySqlite request) {
        if (request.getId() == null) {
            return HttpResp.fail("缺少参数：id", null);
        }
        Integer deleted = request.getDeleted();
        if (deleted == null || (deleted != 0 && deleted != 1)) {
            return HttpResp.fail("状态只能是 0（启用）或 1（禁用）", null);
        }
        try {
            boolean updated = customReplySqliteService.update(new LambdaUpdateWrapper<CustomReplySqlite>()
                    .eq(CustomReplySqlite::getId, request.getId())
                    .set(CustomReplySqlite::getDeleted, deleted));
            if (!updated) {
                return HttpResp.fail("该自定义回复不存在，请刷新列表", null);
            }
        } catch (Exception e) {
            log.error("[webui][/customReply]切换启用状态异常：{}", request.getId(), e);
            return HttpResp.fail("切换异常：" + e.getMessage(), null);
        }
        return HttpResp.success(withCacheTip(deleted == 0 ? "启用成功" : "禁用成功"), null);
    }

    /**
     * 清理没有被任何记录引用的文件
     * <p>
     * 换文件/删记录都不会自动删盘上的文件（同一个文件可能被"复制新增"出来的多条记录共用），
     * 由这个接口统一回收：只删扩展名在白名单里、且 24 小时以上没被引用的文件。
     */
    @PostMapping("/files/cleanup")
    public HttpResp<CleanupResult> cleanupFiles() {
        try {
            List<String> referenced = customReplySqliteService.listAllRelativePaths();
            CleanupResult result = fileStore.cleanupOrphans(referenced);
            if (result.deleted() == 0) {
                return HttpResp.success("没有需要清理的文件", result);
            }
            return HttpResp.success("清理完成：删除 " + result.deleted() + " 个文件，释放 "
                    + MultipartLimits.readable(result.freedBytes()), result);
        } catch (Exception e) {
            log.error("[webui][/customReply]清理无用文件异常", e);
            return HttpResp.fail("清理异常：" + e.getMessage(), null);
        }
    }

    /**
     * 手动重建缓存。
     * <p>
     * 和 bot 的「刷新缓存」共用 {@link LockKeys#systemReload()}：两者改的是同一份运行期状态。
     */
    @PostMapping("/refresh")
    public HttpResp refresh() {
        KeyedGate.Handle gate = KeyedGate.tryEnter(LockKeys.systemReload(), "刷新自定义回复缓存");
        if (gate == null) {
            return HttpResp.fail("运行期状态正在刷新中，请稍候再试", null);
        }
        try (gate) {
            long start = System.currentTimeMillis();
            customReplySqliteService.loadToCache();
            return HttpResp.success("刷新完成，耗时：" + (System.currentTimeMillis() - start) + "ms", null);
        }
    }

    /**
     * 校验 + 归一化 + 落盘 + 落库
     *
     * @param isUpdate true 走更新（保留 id），false 新增
     */
    private HttpResp save(CustomReplySaveReq request, MultipartFile file, boolean isUpdate) {
        CustomReplySqlite entity = new CustomReplySqlite();
        entity.setId(request.getId());

        String error = normalizeCommon(request, entity);
        if (error != null) {
            return HttpResp.fail(error, null);
        }

        CustomReplyTypeEnum replyType = CustomReplyTypeEnum.parse(entity.getCqType());
        String storedRelativePath = null;
        if (CustomReplyTypeEnum.text == replyType) {
            error = normalizeTextReply(request, entity);
        } else {
            if (file != null && !file.isEmpty()) {
                // 有新文件就以新文件为准，忽略手填的 relativePath / url
                error = fileStore.validate(replyType, file);
                if (error == null) {
                    try {
                        storedRelativePath = fileStore.store(replyType, file);
                        entity.setRelativePath(storedRelativePath);
                        entity.setUrl(null);
                        entity.setReply(null);
                    } catch (Exception e) {
                        log.error("[webui][/customReply]自定义回复文件保存失败：{}", file.getOriginalFilename(), e);
                        return HttpResp.fail("文件保存失败：" + e.getMessage(), null);
                    }
                }
            } else {
                error = normalizeMediaSource(request, entity);
            }
        }
        if (error != null) {
            return HttpResp.fail(error, null);
        }
        // 新增默认启用（deleted=0）；修改不动状态，避免"编辑一条禁用数据反而把它打开了"
        entity.setDeleted(0);

        try {
            if (isUpdate) {
                // 显式 set：updateById 会跳过 null 字段，导致"清空回复内容/url"这类改动写不进去
                LambdaUpdateWrapper<CustomReplySqlite> updateWrapper = new LambdaUpdateWrapper<CustomReplySqlite>()
                        .eq(CustomReplySqlite::getId, entity.getId())
                        .set(CustomReplySqlite::getRegex, entity.getRegex())
                        .set(CustomReplySqlite::getReply, entity.getReply())
                        .set(CustomReplySqlite::getCqType, entity.getCqType())
                        .set(CustomReplySqlite::getRelativePath, entity.getRelativePath())
                        .set(CustomReplySqlite::getUrl, entity.getUrl())
                        .set(CustomReplySqlite::getGroupIds, entity.getGroupIds())
                        .set(CustomReplySqlite::getMessageType, entity.getMessageType())
                        .set(CustomReplySqlite::getAtBotMode, entity.getAtBotMode());
                if (!customReplySqliteService.update(updateWrapper)) {
                    fileStore.deleteQuietly(storedRelativePath);
                    return HttpResp.fail("该自定义回复不存在，请刷新列表", null);
                }
            } else {
                customReplySqliteService.save(entity);
            }
        } catch (Exception e) {
            // 落库失败：刚落盘的文件不能留成孤儿
            fileStore.deleteQuietly(storedRelativePath);
            log.error("[webui][/customReply]{}自定义回复异常：{}", isUpdate ? "修改" : "新增",
                    JSONObject.toJSONString(request), e);
            return HttpResp.fail((isUpdate ? "修改" : "新增") + "异常：" + e.getMessage(), null);
        }
        return HttpResp.success(withCacheTip(isUpdate ? "修改成功" : "新增成功"), entity);
    }

    /**
     * 文本回复：内容必填，清掉文件类字段
     */
    private String normalizeTextReply(CustomReplySaveReq request, CustomReplySqlite entity) {
        String reply = request.getReply();
        if (StringUtils.isBlank(reply)) {
            return "文本类型的回复内容不能为空";
        }
        if (reply.length() > MAX_REPLY_LENGTH) {
            return "回复内容不能超过 " + MAX_REPLY_LENGTH + " 个字符";
        }
        entity.setReply(reply);
        // 文本不需要文件字段，顺手清掉，避免在类型之间来回切换留下脏数据
        entity.setRelativePath(null);
        entity.setUrl(null);
        return null;
    }

    /**
     * 没有上传文件时的媒体回复：本地相对路径与外链至少一个
     */
    private String normalizeMediaSource(CustomReplySaveReq request, CustomReplySqlite entity) {
        String relativePath = StringUtils.trimToNull(request.getRelativePath());
        String url = StringUtils.trimToNull(request.getUrl());
        if (relativePath == null && url == null) {
            return "请上传文件，或填写「本地相对路径」/「文件URL」中的至少一个";
        }
        if (relativePath != null && relativePath.length() > MAX_PATH_LENGTH) {
            return "本地相对路径不能超过 " + MAX_PATH_LENGTH + " 个字符";
        }
        if (url != null && url.length() > MAX_PATH_LENGTH) {
            return "文件URL不能超过 " + MAX_PATH_LENGTH + " 个字符";
        }
        entity.setRelativePath(relativePath);
        entity.setUrl(url);
        entity.setReply(null);
        return null;
    }

    /**
     * 数据落库后的统一处理：重建缓存，并把"缓存没刷上"的提示拼进返回文案（改动已入库，只是还未生效）
     */
    private String withCacheTip(String message) {
        String cacheTip = reloadCache();
        return cacheTip == null ? message + "，已生效" : message + "；" + cacheTip;
    }

    /**
     * @return null 表示已生效；否则返回未生效的原因
     */
    private String reloadCache() {
        KeyedGate.Handle gate = KeyedGate.tryEnter(LockKeys.systemReload(), "刷新自定义回复缓存");
        if (gate == null) {
            return "运行期状态正在刷新中，本次改动暂未生效，请稍后点击「刷新缓存」";
        }
        try (gate) {
            customReplySqliteService.loadToCache();
            return null;
        }
    }

    /**
     * 校验并归一化与消息内容无关的字段
     *
     * @return 校验失败的提示；通过返回 null
     */
    private String normalizeCommon(CustomReplySaveReq request, CustomReplySqlite entity) {
        String regex = StringUtils.trimToNull(request.getRegex());
        if (regex == null) {
            return "正则表达式不能为空";
        }
        // 匹配时消息已经统一转成小写再 matches（见 CustomReplyHandler#onMessage），
        // 正则里的大写字母永远不会命中，所以保存时直接归一小写，避免"配了却没反应"
        regex = regex.toLowerCase();
        if (regex.length() > MAX_REGEX_LENGTH) {
            return "正则表达式不能超过 " + MAX_REGEX_LENGTH + " 个字符";
        }
        try {
            Pattern.compile(regex);
        } catch (PatternSyntaxException e) {
            return "正则表达式不合法：" + e.getDescription();
        }
        entity.setRegex(regex);

        // 白名单只认 CustomReplyTypeEnum，与 bot 端发送共用一份；空值按 text 处理（兼容老数据）
        CustomReplyTypeEnum replyType = CustomReplyTypeEnum.parse(request.getCqType());
        if (replyType == null) {
            return "消息类型只支持 " + CustomReplyTypeEnum.names();
        }
        entity.setCqType(replyType.name());

        String messageType = StringUtils.trimToNull(request.getMessageType());
        if (messageType != null
                && !MessageTypeEnum.group.getType().equals(messageType)
                && !MessageTypeEnum.privat.getType().equals(messageType)) {
            return "触发范围不合法";
        }
        entity.setMessageType(messageType);

        Set<String> groupIds = new LinkedHashSet<>();
        if (StringUtils.isNotBlank(request.getGroupIds())) {
            for (String item : request.getGroupIds().split(",")) {
                String groupId = item.trim();
                if (groupId.isEmpty()) {
                    continue;
                }
                if (!StringUtils.isNumeric(groupId)) {
                    return "群号只能是数字：" + groupId;
                }
                groupIds.add(groupId);
            }
        }
        entity.setGroupIds(groupIds.isEmpty() ? null : String.join(",", groupIds));

        String rawAtBotMode = StringUtils.trimToNull(request.getAtBotMode());
        // atAny 带大小写，归一成枚举名而不是 toLowerCase，否则库里会出现 atany 这种跟枚举对不上的值
        String atBotMode = rawAtBotMode == null
                ? AtBotModeEnum.required.name()
                : AtBotModeEnum.canonical(rawAtBotMode);
        if (atBotMode == null) {
            return "触发@模式不合法";
        }
        entity.setAtBotMode(atBotMode);
        return null;
    }
}
