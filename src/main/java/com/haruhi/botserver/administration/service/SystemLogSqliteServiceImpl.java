package com.haruhi.botserver.administration.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.administration.persistence.entity.SystemLogSqlite;
import com.haruhi.botserver.administration.persistence.mapper.SystemLogSqliteMapper;
import com.haruhi.botserver.administration.model.RecentErrorLogResp;
import com.haruhi.botserver.administration.model.SystemLogQueryReq;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.shared.util.ImageUtil;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;
import java.util.Objects;

@Service
public class SystemLogSqliteServiceImpl extends ServiceImpl<SystemLogSqliteMapper, SystemLogSqlite>
        implements SystemLogSqliteService {

    @Override
    public IPage<SystemLogSqlite> search(SystemLogQueryReq request) {
        LambdaQueryWrapper<SystemLogSqlite> queryWrapper = new LambdaQueryWrapper<SystemLogSqlite>()
                .eq(StringUtils.isNotBlank(request.getTraceId()), SystemLogSqlite::getTraceId, request.getTraceId())
                .eq(StringUtils.isNotBlank(request.getLevel()), SystemLogSqlite::getLevel, request.getLevel())
                .like(StringUtils.isNotBlank(request.getBusinessModule()), SystemLogSqlite::getBusinessModule, request.getBusinessModule())
                .eq(Objects.nonNull(request.getGroupId()), SystemLogSqlite::getGroupId, request.getGroupId())
                .eq(Objects.nonNull(request.getUserId()), SystemLogSqlite::getUserId, request.getUserId())
                .like(StringUtils.isNotBlank(request.getLoggerName()), SystemLogSqlite::getLoggerName, request.getLoggerName())
                .like(StringUtils.isNotBlank(request.getClassName()), SystemLogSqlite::getClassName, request.getClassName())
                .like(StringUtils.isNotBlank(request.getMethodName()), SystemLogSqlite::getMethodName, request.getMethodName())
                .like(StringUtils.isNotBlank(request.getThreadName()), SystemLogSqlite::getThreadName, request.getThreadName())
                .like(StringUtils.isNotBlank(request.getMessage()), SystemLogSqlite::getMessage, request.getMessage())
                .like(StringUtils.isNotBlank(request.getThrowable()), SystemLogSqlite::getThrowable, request.getThrowable())
                .eq(StringUtils.isNotBlank(request.getRequestMethod()), SystemLogSqlite::getRequestMethod, request.getRequestMethod())
                .like(StringUtils.isNotBlank(request.getRequestUri()), SystemLogSqlite::getRequestUri, request.getRequestUri())
                .like(StringUtils.isNotBlank(request.getClientIp()), SystemLogSqlite::getClientIp, request.getClientIp())
                .like(StringUtils.isNotBlank(request.getUserName()), SystemLogSqlite::getUserName, request.getUserName())
                .like(StringUtils.isNotBlank(request.getHandlerClass()), SystemLogSqlite::getHandlerClass, request.getHandlerClass())
                .like(StringUtils.isNotBlank(request.getHandlerMethod()), SystemLogSqlite::getHandlerMethod, request.getHandlerMethod());

        applyTimeRange(queryWrapper, request.getDatetimerange());
        queryWrapper.orderByDesc(SystemLogSqlite::getCreateTime).orderByDesc(SystemLogSqlite::getId);

        IPage<SystemLogSqlite> page = this.page(new Page<>(request.getCurrentPage(), request.getPageSize()), queryWrapper);
        page.getRecords().forEach(log -> {
            if (log.getGroupId() != null) {
                log.setGroupAvatarUrl(ImageUtil.getGroupAvatarUrl(log.getGroupId(), false));
            }
            if (log.getUserId() != null) {
                log.setUserAvatarUrl(ImageUtil.getAvatarUrl(log.getUserId(), false));
            }
        });
        return page;
    }

    @Override
    public RecentErrorLogResp recentErrorLogs() {
        String startTime = DateTimeUtil.dateTimeFormat(
                DateTimeUtil.addHour(new Date(), -24), DateTimeUtil.PatternEnum.yyyyMMddHHmmssSSS);

        long total = this.count(new LambdaQueryWrapper<SystemLogSqlite>()
                .eq(SystemLogSqlite::getLevel, "ERROR")
                .ge(SystemLogSqlite::getCreateTime, startTime));

        List<SystemLogSqlite> records = this.page(new Page<>(1, 10, false),
                new LambdaQueryWrapper<SystemLogSqlite>()
                        .select(SystemLogSqlite::getId, SystemLogSqlite::getLevel, SystemLogSqlite::getBusinessModule,
                                SystemLogSqlite::getClassName, SystemLogSqlite::getMethodName, SystemLogSqlite::getThreadName,
                                SystemLogSqlite::getMessage, SystemLogSqlite::getThrowable, SystemLogSqlite::getRequestMethod,
                                SystemLogSqlite::getRequestUri, SystemLogSqlite::getCreateTime)
                        .eq(SystemLogSqlite::getLevel, "ERROR")
                        .ge(SystemLogSqlite::getCreateTime, startTime)
                        .orderByDesc(SystemLogSqlite::getCreateTime)
                        .orderByDesc(SystemLogSqlite::getId)).getRecords();

        RecentErrorLogResp resp = new RecentErrorLogResp();
        resp.setTotal(total);
        resp.setRecords(records);
        return resp;
    }

    private void applyTimeRange(LambdaQueryWrapper<SystemLogSqlite> queryWrapper, List<String> datetimerange) {
        if (CollectionUtils.isEmpty(datetimerange)) {
            return;
        }
        String startTime = normalizeStartTime(datetimerange.get(0));
        if (StringUtils.isNotBlank(startTime)) {
            queryWrapper.ge(SystemLogSqlite::getCreateTime, startTime);
        }
        if (datetimerange.size() < 2) {
            return;
        }
        String endTime = normalizeEndTime(datetimerange.get(1));
        if (StringUtils.isNotBlank(endTime)) {
            queryWrapper.le(SystemLogSqlite::getCreateTime, endTime);
        }
    }

    private String normalizeStartTime(String time) {
        if (StringUtils.isBlank(time) || time.contains(".")) {
            return time;
        }
        return time + ".000";
    }

    private String normalizeEndTime(String time) {
        if (StringUtils.isBlank(time) || time.contains(".")) {
            return time;
        }
        return time + ".999";
    }
}
