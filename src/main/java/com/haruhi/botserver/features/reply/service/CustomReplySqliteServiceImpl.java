package com.haruhi.botserver.features.reply.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.features.reply.model.AtBotModeEnum;
import com.haruhi.botserver.features.reply.model.CustomReplyQueryReq;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.features.reply.handler.CustomReplyHandler;
import com.haruhi.botserver.features.reply.persistence.mapper.CustomReplySqliteMapper;
import com.haruhi.botserver.integration.onebot.model.MessageHolderTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
public class CustomReplySqliteServiceImpl extends ServiceImpl<CustomReplySqliteMapper, CustomReplySqlite>
        implements CustomReplySqliteService {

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
}
