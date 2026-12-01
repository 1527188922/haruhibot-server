package com.haruhi.botserver.administration.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.administration.model.BotOnlineRecordQueryReq;
import com.haruhi.botserver.administration.model.BotOnlineRecordResp;
import com.haruhi.botserver.administration.persistence.entity.BotOnlineRecordSqlite;
import com.haruhi.botserver.administration.persistence.mapper.BotOnlineRecordMapper;
import com.haruhi.botserver.shared.util.CommonUtil;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

@Service
public class BotOnlineRecordServiceImpl extends ServiceImpl<BotOnlineRecordMapper, BotOnlineRecordSqlite>
        implements BotOnlineRecordService {

    /**
     * 查询页默认时间范围：近一周
     */
    private static final long DEFAULT_RANGE_MILLIS = 7L * 24 * 60 * 60 * 1000;

    @Override
    public List<BotOnlineRecordSqlite> listLatest(Long selfId, int limit) {
        if (selfId == null || limit <= 0) {
            return Collections.emptyList();
        }
        return list(new LambdaQueryWrapper<BotOnlineRecordSqlite>()
                .eq(BotOnlineRecordSqlite::getSelfId, selfId)
                .orderByDesc(BotOnlineRecordSqlite::getEventTime)
                .orderByDesc(BotOnlineRecordSqlite::getId)
                .last("LIMIT " + limit));
    }

    @Override
    public IPage<BotOnlineRecordResp> search(BotOnlineRecordQueryReq request) {
        long now = System.currentTimeMillis();
        long startTime = request.getStartTime() != null ? request.getStartTime() : now - DEFAULT_RANGE_MILLIS;

        LambdaQueryWrapper<BotOnlineRecordSqlite> queryWrapper = new LambdaQueryWrapper<BotOnlineRecordSqlite>()
                .eq(request.getSelfId() != null, BotOnlineRecordSqlite::getSelfId, request.getSelfId())
                .eq(StringUtils.isNotBlank(request.getSubType()), BotOnlineRecordSqlite::getSubType, request.getSubType())
                .ge(BotOnlineRecordSqlite::getEventTime, startTime)
                .le(request.getEndTime() != null, BotOnlineRecordSqlite::getEventTime, request.getEndTime())
                .orderByDesc(BotOnlineRecordSqlite::getEventTime)
                .orderByDesc(BotOnlineRecordSqlite::getId);

        IPage<BotOnlineRecordSqlite> page = this.page(
                new Page<>(request.getCurrentPage(), request.getPageSize()), queryWrapper);
        return page.convert(this::toResp);
    }

    private BotOnlineRecordResp toResp(BotOnlineRecordSqlite record) {
        BotOnlineRecordResp resp = new BotOnlineRecordResp();
        resp.setId(record.getId());
        resp.setSelfId(record.getSelfId());
        resp.setAvatarUrl(record.getSelfId() == null ? null : CommonUtil.getAvatarUrl(record.getSelfId(), false));
        resp.setSessionId(record.getSessionId());
        resp.setSubType(record.getSubType());
        resp.setEventText(BotOnlineRecordService.eventText(record.getSubType()));
        resp.setOnline(BotOnlineRecordService.isOnline(record.getSubType()));
        resp.setEventTime(record.getEventTime());
        resp.setCreateTime(record.getCreateTime());
        resp.setRaw(record.getRaw());
        return resp;
    }
}
