package com.haruhi.botserver.features.reply.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.features.reply.model.AtBotModeEnum;
import com.haruhi.botserver.features.reply.model.CustomReplyBatchUpdateReq;
import com.haruhi.botserver.features.reply.model.CustomReplyGroup;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupAttr;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupDetail;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupQuery;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupQueryReq;
import com.haruhi.botserver.features.reply.model.CustomReplyQueryReq;
import com.haruhi.botserver.features.reply.model.CustomReplyStats;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.features.reply.handler.CustomReplyHandler;
import com.haruhi.botserver.features.reply.persistence.mapper.CustomReplySqliteMapper;
import com.haruhi.botserver.integration.onebot.model.MessageHolderTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class CustomReplySqliteServiceImpl extends ServiceImpl<CustomReplySqliteMapper, CustomReplySqlite>
        implements CustomReplySqliteService {

    /**
     * 分组列表一页最多多少条（正则数，不是回复数）
     */
    private static final int MAX_GROUP_PAGE_SIZE = 200;

    /**
     * 明细面板一次最多返回多少条，防止某组被灌几千条把浏览器卡死
     */
    private static final int MAX_GROUP_DETAIL = 500;

    /**
     * 批量操作一次最多涉及多少个正则
     */
    private static final int MAX_BATCH_GROUPS = 500;

    /**
     * 触发范围的"群聊+私聊"：库里存 null，接口上用一个明确的值表示"设为不限"
     */
    private static final String MESSAGE_TYPE_ALL = "all";

    @Override
    public void loadToCache() {
        // 只加载启用中的（deleted=0）：禁用的留在库里供管理端维护，但不参与匹配
        List<CustomReplySqlite> all = this.list(new LambdaQueryWrapper<CustomReplySqlite>()
                .eq(CustomReplySqlite::getDeleted, 0));
        if(CollectionUtils.isEmpty(all)){
            // 覆盖式重建：数据被删空时缓存也要跟着空，否则会按老数据继续回复
            CustomReplyHandler.clearCache();
            log.info("自定义回复数据加载到内存完成，数据总量：0");
            return;
        }
        Map<String, List<CustomReplySqlite>> groupMap = all.stream()
                .collect(Collectors.groupingBy(CustomReplySqlite::getRegex, Collectors.toList()));
        CustomReplyHandler.replaceCache(groupMap);
        log.info("自定义回复数据加载到内存成功，数据总量：{}，分组后的数量：{}",all.size(),groupMap.size());
    }

    @Override
    public void clearCache() {
        CustomReplyHandler.clearCache();
    }

    @Override
    public IPage<CustomReplySqlite> search(CustomReplyQueryReq request) {
        // 列表不做状态过滤：禁用的数据也要看得见，才能在页面上改回启用
        LambdaQueryWrapper<CustomReplySqlite> queryWrapper = new LambdaQueryWrapper<CustomReplySqlite>()
                .eq(request.getDeleted() != null, CustomReplySqlite::getDeleted, request.getDeleted())
                .like(StringUtils.isNotBlank(request.getRegex()), CustomReplySqlite::getRegex, request.getRegex())
                .like(StringUtils.isNotBlank(request.getReply()), CustomReplySqlite::getReply, request.getReply())
                .eq(StringUtils.isNotBlank(request.getMessageType()), CustomReplySqlite::getMessageType, request.getMessageType());

        // cq_type / at_bot_mode 都有"空值等同于默认值"的语义（老数据没写这两列），
        // 所以按默认值筛选时要把空值一起带上
        String cqType = StringUtils.trimToNull(request.getCqType());
        if (cqType != null) {
            if (MessageHolderTypeEnum.text.name().equals(cqType)) {
                queryWrapper.and(w -> w.eq(CustomReplySqlite::getCqType, cqType)
                        .or().isNull(CustomReplySqlite::getCqType)
                        .or().eq(CustomReplySqlite::getCqType, ""));
            } else {
                queryWrapper.eq(CustomReplySqlite::getCqType, cqType);
            }
        }
        String atBotMode = StringUtils.trimToNull(request.getAtBotMode());
        if (atBotMode != null) {
            if (AtBotModeEnum.required.name().equals(atBotMode)) {
                queryWrapper.and(w -> w.eq(CustomReplySqlite::getAtBotMode, atBotMode)
                        .or().isNull(CustomReplySqlite::getAtBotMode)
                        .or().eq(CustomReplySqlite::getAtBotMode, ""));
            } else {
                queryWrapper.eq(CustomReplySqlite::getAtBotMode, atBotMode);
            }
        }

        // 同一个 regex 的多条数据是"随机回复组"，排在一起便于对照维护
        queryWrapper.orderByAsc(CustomReplySqlite::getRegex).orderByAsc(CustomReplySqlite::getId);

        IPage<CustomReplySqlite> pageInfo = this.page(new Page<>(request.getCurrentPage(), request.getPageSize()), queryWrapper);
        fillGroupCount(pageInfo.getRecords());
        return pageInfo;
    }

    @Override
    public IPage<CustomReplyGroup> searchGroups(CustomReplyGroupQueryReq request) {
        CustomReplyGroupQueryReq req = request == null ? new CustomReplyGroupQueryReq() : request;

        int pageSize = Math.min(Math.max(req.getPageSize(), 1), MAX_GROUP_PAGE_SIZE);
        int currentPage = Math.max(req.getCurrentPage(), 1);
        CustomReplyGroupQuery query = toGroupQuery(req, pageSize, currentPage);

        Long counted = baseMapper.countGroups(query);
        long total = counted == null ? 0L : counted;

        // 分组分页的 total 是"组数"，插件自动 count 会数成行数，这里自己算完关掉它
        Page<CustomReplyGroup> page = new Page<>(currentPage, pageSize, total);
        page.setSearchCount(false);
        if (total > 0) {
            List<CustomReplyGroup> groups = baseMapper.searchGroups(query);
            fillGroupAttrs(groups);
            page.setRecords(groups);
        }
        return page;
    }

    @Override
    public CustomReplyGroupDetail groupDetail(String regex) {
        String value = StringUtils.trimToNull(regex);
        CustomReplyGroupDetail detail = new CustomReplyGroupDetail();
        if (value == null) {
            return detail;
        }
        detail.setRegex(value);
        long total = this.count(new LambdaQueryWrapper<CustomReplySqlite>()
                .eq(CustomReplySqlite::getRegex, value));
        detail.setTotal(total);
        if (total == 0) {
            return detail;
        }
        // 组内一般就几条，一次给全；真被灌到几百条时按上限截断，由 truncated 告诉前端
        List<CustomReplySqlite> records = this.list(new LambdaQueryWrapper<CustomReplySqlite>()
                .eq(CustomReplySqlite::getRegex, value)
                .orderByAsc(CustomReplySqlite::getId)
                .last("LIMIT " + MAX_GROUP_DETAIL));
        detail.setRecords(records);
        detail.setTruncated(total > records.size());
        return detail;
    }

    @Override
    public CustomReplyStats stats() {
        CustomReplyStats totals = baseMapper.selectTotals();
        if (totals == null) {
            totals = new CustomReplyStats();
        }
        CustomReplyStats groupStats = baseMapper.selectGroupStats();
        if (groupStats != null) {
            totals.setAllEnabledRegexTotal(groupStats.getAllEnabledRegexTotal());
            totals.setAllDisabledRegexTotal(groupStats.getAllDisabledRegexTotal());
            totals.setMixedRegexTotal(groupStats.getMixedRegexTotal());
        }
        return totals;
    }

    @Override
    public int batchUpdate(CustomReplyBatchUpdateReq request) {
        if (request == null || request.isEmpty()) {
            return 0;
        }
        List<String> regexList = normalizeRegexList(request.getRegexList());
        if (regexList.isEmpty()) {
            return 0;
        }
        LambdaUpdateWrapper<CustomReplySqlite> wrapper = new LambdaUpdateWrapper<CustomReplySqlite>()
                .in(CustomReplySqlite::getRegex, regexList);
        if (request.getMessageType() != null) {
            // "all" = 群聊+私聊，落库为 null；其余按原值写
            wrapper.set(CustomReplySqlite::getMessageType,
                    MESSAGE_TYPE_ALL.equals(request.getMessageType()) ? null : request.getMessageType());
        }
        if (request.getAtBotMode() != null) {
            wrapper.set(CustomReplySqlite::getAtBotMode, request.getAtBotMode());
        }
        if (request.getDeleted() != null) {
            wrapper.set(CustomReplySqlite::getDeleted, request.getDeleted());
        }
        if (request.getGroupIds() != null) {
            // "all" = 不限群，落库为 null；其余是已经归一过的逗号串
            wrapper.set(CustomReplySqlite::getGroupIds,
                    CustomReplyBatchUpdateReq.GROUP_IDS_ALL.equals(request.getGroupIds())
                            ? null : request.getGroupIds());
        }
        return baseMapper.update(null, wrapper);
    }

    @Override
    public int deleteGroups(List<String> regexList) {
        List<String> list = normalizeRegexList(regexList);
        if (list.isEmpty()) {
            return 0;
        }
        return baseMapper.delete(new LambdaQueryWrapper<CustomReplySqlite>()
                .in(CustomReplySqlite::getRegex, list));
    }

    @Override
    public List<String> listAllRelativePaths() {
        // 禁用的记录同样占着文件，清理孤儿文件时要把它们算作"被引用"
        QueryWrapper<CustomReplySqlite> queryWrapper = new QueryWrapper<CustomReplySqlite>()
                .select("relative_path")
                .isNotNull("relative_path");
        return this.list(queryWrapper).stream()
                .map(CustomReplySqlite::getRelativePath)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * 补齐每条数据所属分组的条数，列表上用来说明"这一组有几条随机回复"。
     * 只统计启用中的数据：禁用的不会被抽到，算进去会误导
     */
    private void fillGroupCount(List<CustomReplySqlite> records) {
        if (CollectionUtils.isEmpty(records)) {
            return;
        }
        List<String> regexList = records.stream()
                .map(CustomReplySqlite::getRegex)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .collect(Collectors.toList());
        if (CollectionUtils.isEmpty(regexList)) {
            return;
        }
        QueryWrapper<CustomReplySqlite> countWrapper = new QueryWrapper<CustomReplySqlite>()
                .select("regex", "COUNT(1) AS group_count")
                .eq("deleted", 0)
                .in("regex", regexList)
                .groupBy("regex");
        List<Map<String, Object>> countList = this.listMaps(countWrapper);
        Map<String, Integer> countMap = new HashMap<>(countList.size());
        for (Map<String, Object> item : countList) {
            Object regex = item.get("regex");
            Object count = item.get("group_count");
            if (regex != null && count instanceof Number number) {
                countMap.put(regex.toString(), number.intValue());
            }
        }
        for (CustomReplySqlite record : records) {
            // 整组都被禁用时是 0，前端不显示"随机 N 条"
            record.setGroupCount(countMap.getOrDefault(record.getRegex(), 0));
        }
    }

    /**
     * 补齐每个分组的属性取值与"是否混合"。
     * <p>
     * 一次查当前页所有正则的属性分布，避免每组一条 SQL。触发范围 / @模式 / 群号在库里是逐行存的
     * （handler 逐行校验，同组可以不同），所以这里只能给出取值集合，不能合成"组的单一属性"。
     */
    private void fillGroupAttrs(List<CustomReplyGroup> groups) {
        if (CollectionUtils.isEmpty(groups)) {
            return;
        }
        List<String> regexList = groups.stream()
                .map(CustomReplyGroup::getRegex)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .collect(Collectors.toList());
        if (CollectionUtils.isEmpty(regexList)) {
            return;
        }
        Map<String, List<CustomReplyGroupAttr>> attrMap = baseMapper.listGroupAttrs(regexList).stream()
                .collect(Collectors.groupingBy(CustomReplyGroupAttr::getRegex));

        for (CustomReplyGroup group : groups) {
            Set<String> cqTypes = new LinkedHashSet<>();
            Set<String> messageTypes = new LinkedHashSet<>();
            Set<String> atBotModes = new LinkedHashSet<>();
            boolean hasGroupIds = false;
            boolean hasUnlimitedRows = false;

            for (CustomReplyGroupAttr attr : attrMap.getOrDefault(group.getRegex(), List.of())) {
                // cq_type / message_type / at_bot_mode 已在 SQL 里归一，这里不用再处理空值
                cqTypes.add(attr.getCqType());
                messageTypes.add(attr.getMessageType());
                atBotModes.add(attr.getAtBotMode());
                if (StringUtils.isBlank(attr.getGroupIds())) {
                    hasUnlimitedRows = true;
                } else {
                    hasGroupIds = true;
                }
            }

            group.setCqTypes(new ArrayList<>(cqTypes));
            group.setMessageTypes(new ArrayList<>(messageTypes));
            group.setAtBotModes(new ArrayList<>(atBotModes));
            group.setHasGroupIds(hasGroupIds);
            group.setGroupIdsMixed(hasGroupIds && hasUnlimitedRows);
            group.setMixed(cqTypes.size() > 1 || messageTypes.size() > 1 || atBotModes.size() > 1
                    || (hasGroupIds && hasUnlimitedRows));
        }
    }

    private CustomReplyGroupQuery toGroupQuery(CustomReplyGroupQueryReq request, int pageSize, int currentPage) {
        CustomReplyGroupQuery query = new CustomReplyGroupQuery();
        // 正则存的是小写，关键字也按小写匹配（SQL 里再用 LOWER 兜住老数据的大写正则）
        query.setRegexPattern(lowerCase(likePattern(request.getRegex())));
        query.setReplyPattern(likePattern(request.getReply()));
        query.setCqType(StringUtils.trimToNull(request.getCqType()));
        query.setMessageType(StringUtils.trimToNull(request.getMessageType()));
        query.setAtBotMode(StringUtils.trimToNull(request.getAtBotMode()));
        query.setStatus(StringUtils.trimToNull(request.getStatus()));
        query.setOrderBy(StringUtils.defaultIfBlank(request.getOrderBy(), "regex"));
        query.setLimit(pageSize);
        query.setOffset((currentPage - 1) * pageSize);
        return query;
    }

    /**
     * 转成 LIKE 的匹配串：转义 {@code ! % _}，否则用户输入一个 % 就会命中全部。
     * 转义符用 {@code !} 而不是反斜杠：反斜杠在 MySQL 的字符串字面量里还要再转一次，{@code !} 两边都干净。
     */
    private static String likePattern(String keyword) {
        String value = StringUtils.trimToNull(keyword);
        if (value == null) {
            return null;
        }
        return "%" + value.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    /**
     * 正则保存时统一小写，搜关键字也跟着小写，配合 SQL 里的 {@code LOWER(regex)} 做到大小写都搜得到
     */
    private static String lowerCase(String value) {
        return value == null ? null : value.toLowerCase();
    }

    /**
     * 批量操作的正则列表：去空、去重、限个上限（防止一条请求带几万个正则）
     */
    private static List<String> normalizeRegexList(List<String> regexList) {
        if (CollectionUtils.isEmpty(regexList)) {
            return List.of();
        }
        return regexList.stream()
                .map(StringUtils::trimToNull)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .limit(MAX_BATCH_GROUPS)
                .collect(Collectors.toList());
    }
}
