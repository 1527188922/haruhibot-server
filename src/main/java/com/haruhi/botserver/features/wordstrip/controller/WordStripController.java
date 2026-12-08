package com.haruhi.botserver.features.wordstrip.controller;

import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.shared.model.HttpResp;
import com.haruhi.botserver.features.wordstrip.persistence.entity.WordStripSqlite;
import com.haruhi.botserver.features.wordstrip.service.WordStripSqliteService;
import com.haruhi.botserver.features.wordstrip.model.WordStripQueryReq;
import com.haruhi.botserver.infrastructure.concurrent.KeyedGate;
import com.haruhi.botserver.shared.util.LockKeys;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@RestController
@RequestMapping(SysConstants.CONTEXT_PATH+"/wordStrip")
public class WordStripController {


    @Autowired
    private WordStripSqliteService wordStripService;


    @PostMapping("/search")
    public HttpResp<IPage<WordStripSqlite>> search(@RequestBody WordStripQueryReq request) {
        IPage<WordStripSqlite> list = wordStripService.search(request, true);
        return HttpResp.success(list);
    }

    @PostMapping("/deleteBatch")
    public HttpResp search(@RequestBody List<WordStripSqlite> request) {
        List<Long> ids = request.stream()
                .map(WordStripSqlite::getId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (CollectionUtils.isEmpty(ids)) {
            return HttpResp.fail("无数据",null);
        }
        try {
            wordStripService.removeByIds(ids);
            return HttpResp.success("删除完成",null);
        }catch (Exception e){
            log.error("[webui][/wordStrip]删除词条异常：{}", JSONObject.toJSONString(request),e);
            return HttpResp.fail("删除异常："+e.getMessage(),null);
        }
    }

    /**
     * 重建词条缓存。
     * <p>
     * 词条缓存是"运行期状态"的一部分（{@code SystemService.clearCache()} 也会清它），
     * 所以这里和 bot 的「刷新缓存」共用 {@link LockKeys#systemReload()}：
     * 拆成两个 key 就等于允许"子集刷新"和"全量刷新"同时改同一份缓存。
     * 代价是这两个管理动作互相排队（都是手动低频操作，粒度粗一点更安全）。
     */
    @PostMapping("/refresh")
    public HttpResp refreshCache() {
        KeyedGate.Handle gate = KeyedGate.tryEnter(LockKeys.systemReload(), "刷新词条缓存");
        if (gate == null) {
            return HttpResp.fail("运行期状态正在刷新中，请稍候再试", null);
        }
        try (gate) {
            long l = System.currentTimeMillis();
            wordStripService.clearCache();
            wordStripService.loadWordStrip();
            long l1 = System.currentTimeMillis() - l;
            return HttpResp.success("刷新完成，耗时："+l1,null);
        }
    }


}
