package com.haruhi.botserver.features.reply.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.haruhi.botserver.features.reply.model.CustomReplyBatchUpdateReq;
import com.haruhi.botserver.features.reply.model.CustomReplyGroup;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupDetail;
import com.haruhi.botserver.features.reply.model.CustomReplyGroupQueryReq;
import com.haruhi.botserver.features.reply.model.CustomReplyStats;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.features.reply.persistence.mapper.CustomReplySqliteMapper;
import com.haruhi.botserver.features.reply.support.CustomReplyTestDb;
import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 正则视图（分组查询 / 明细 / 统计 / 整组修改）的真实数据库测试。
 * <p>
 * 夹具：4 个正则 7 条回复，其中
 * <ul>
 *     <li>{@code ^你好$} 3 条且配置不一致（范围 / @模式 / 群号），1 条禁用 —— 用来验证混合标记；</li>
 *     <li>{@code ^抽奖$} 2 条全禁用 —— 用来验证 all_off 与"组消失"；</li>
 *     <li>{@code ^坏词$} 是老数据（cq_type 空串、仅私聊）—— 用来验证空值归一。</li>
 * </ul>
 */
class CustomReplyGroupServiceTest {

    private SqlSession session;
    private CustomReplySqliteServiceImpl service;
    private CustomReplySqliteMapper mapper;

    @BeforeEach
    void setUp() {
        session = CustomReplyTestDb.openSession();
        mapper = session.getMapper(CustomReplySqliteMapper.class);
        service = CustomReplyTestDb.newService(session);

        insert("^你好$", "你也好", "text", null, null, null, 0);
        insert("^你好$", "好呀", "text", "group", "optional", "123", 0);
        insert("^你好$", "在的", "text", "group", "optional", "123", 1);
        insert("^图片$", null, "image", "group", "required", null, 0);
        insert("^抽奖$", "再来一次", "text", "group", "required", null, 1);
        insert("^抽奖$", "中了", "text", "group", "required", null, 1);
        insert("^坏词$", "不许说", "", "private", "forbidden", null, 0);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    @Test
    void groupSearchCountsRegexesInsteadOfReplyRows() {
        IPage<CustomReplyGroup> page = service.searchGroups(new CustomReplyGroupQueryReq());

        assertEquals(4, page.getTotal(), "分页的 total 必须是正则数，不是回复条数");
        assertEquals(List.of("^你好$", "^图片$", "^坏词$", "^抽奖$"),
                page.getRecords().stream().map(CustomReplyGroup::getRegex).toList());
        assertEquals(List.of(3, 1, 1, 2),
                page.getRecords().stream().map(CustomReplyGroup::getReplyCount).toList(),
                "回复数要含禁用");
        assertEquals(List.of(2, 1, 1, 0),
                page.getRecords().stream().map(CustomReplyGroup::getEnabledCount).toList());
    }

    @Test
    void groupAttrsExposeDistinctValuesAndMixedFlag() {
        CustomReplyGroup greeting = group("^你好$");

        assertEquals(Set.of("text"), Set.copyOf(greeting.getCqTypes()));
        assertEquals(Set.of("all", "group"), Set.copyOf(greeting.getMessageTypes()),
                "空值要归一成 all（群聊+私聊）");
        assertEquals(Set.of("required", "optional"), Set.copyOf(greeting.getAtBotModes()),
                "空值要归一成 required");
        assertTrue(greeting.isHasGroupIds());
        assertTrue(greeting.isGroupIdsMixed(), "有的行限定了群、有的没限定");
        assertTrue(greeting.isMixed());

        CustomReplyGroup image = group("^图片$");
        assertFalse(image.isMixed(), "单条组不可能是混合");
        assertFalse(image.isHasGroupIds());
    }

    @Test
    void filterByReplyKeepsWholeGroupCount() {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setReply("好呀");

        IPage<CustomReplyGroup> page = service.searchGroups(request);

        assertEquals(1, page.getTotal());
        assertEquals("^你好$", page.getRecords().get(0).getRegex());
        assertEquals(3, page.getRecords().get(0).getReplyCount(),
                "按回复内容筛的是组，回复数仍要是整组条数，不能变成命中数");
    }

    @Test
    void filterByCqTypeTextIncludesLegacyRows() {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setCqType("text");

        assertEquals(List.of("^你好$", "^坏词$", "^抽奖$"),
                service.searchGroups(request).getRecords().stream().map(CustomReplyGroup::getRegex).toList(),
                "cq_type 为空串的老数据也要算作文本");
    }

    @Test
    void filterByAtBotModeRequiredIncludesLegacyRows() {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setAtBotMode("required");

        assertEquals(List.of("^你好$", "^图片$", "^抽奖$"),
                service.searchGroups(request).getRecords().stream().map(CustomReplyGroup::getRegex).toList(),
                "at_bot_mode 为空的老数据等价于 required");
    }

    @Test
    void filterByMessageTypeAll() {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setMessageType("all");

        assertEquals(List.of("^你好$"),
                service.searchGroups(request).getRecords().stream().map(CustomReplyGroup::getRegex).toList());
    }

    @Test
    void filterByGroupStatus() {
        assertEquals(List.of("^图片$", "^坏词$"), regexesWithStatus("all_on"));
        assertEquals(List.of("^你好$"), regexesWithStatus("partial"));
        assertEquals(List.of("^抽奖$"), regexesWithStatus("all_off"));
    }

    @Test
    void orderByReplyCountPutsBiggestGroupFirst() {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setOrderBy("replyCount");

        assertEquals(List.of("^你好$", "^抽奖$", "^图片$", "^坏词$"),
                service.searchGroups(request).getRecords().stream().map(CustomReplyGroup::getRegex).toList());
    }

    @Test
    void paginationKeepsGroupTotal() {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setCurrentPage(1);
        request.setPageSize(2);

        IPage<CustomReplyGroup> page = service.searchGroups(request);

        assertEquals(4, page.getTotal(), "翻页不能把 total 变成行数");
        assertEquals(2, page.getRecords().size());
    }

    @Test
    void likeWildcardsInKeywordAreEscaped() {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setRegex("%");

        assertEquals(0, service.searchGroups(request).getTotal(), "输入的 % 要当成普通字符，不能命中全部");
    }

    /**
     * 正则按小写保存，老数据里可能还有大写：关键字大小写都要搜得到
     */
    @Test
    void searchRegexKeywordIsCaseInsensitive() {
        insert("^ABC$", "老数据大写", "text", "group", "required", null, 0);

        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setRegex("abc");

        assertEquals(1, service.searchGroups(request).getTotal());
        assertEquals("^ABC$", service.searchGroups(request).getRecords().get(0).getRegex());
    }

    @Test
    void groupDetailReturnsAllRowsIncludingDisabled() {
        CustomReplyGroupDetail detail = service.groupDetail("^你好$");

        assertEquals("^你好$", detail.getRegex());
        assertEquals(3, detail.getTotal());
        assertFalse(detail.isTruncated());
        assertEquals(List.of("你也好", "好呀", "在的"),
                detail.getRecords().stream().map(CustomReplySqlite::getReply).toList(),
                "明细要按 id 升序且包含禁用项");
    }

    @Test
    void groupDetailOfUnknownRegexIsEmpty() {
        CustomReplyGroupDetail detail = service.groupDetail("^不存在$");

        assertEquals(0, detail.getTotal());
        assertTrue(detail.getRecords().isEmpty());
    }

    @Test
    void batchUpdateOnlyTouchesAllowedColumns() {
        CustomReplyBatchUpdateReq request = new CustomReplyBatchUpdateReq();
        request.setRegexList(List.of("^你好$"));
        request.setMessageType("all");
        request.setAtBotMode("optional");
        request.setDeleted(0);

        assertEquals(3, service.batchUpdate(request), "整组 3 条都要改到");

        CustomReplyGroupDetail detail = service.groupDetail("^你好$");
        for (CustomReplySqlite row : detail.getRecords()) {
            assertNull(row.getMessageType(), "all 落库为 null");
            assertEquals("optional", row.getAtBotMode());
            assertEquals(0, row.getDeleted());
            assertEquals("text", row.getCqType(), "整组修改不能动消息类型");
        }
        assertEquals(List.of("你也好", "好呀", "在的"),
                detail.getRecords().stream().map(CustomReplySqlite::getReply).toList(),
                "整组修改不能动回复内容");
        assertEquals(Arrays.asList(null, "123", "123"),
                detail.getRecords().stream().map(CustomReplySqlite::getGroupIds).toList(),
                "没给 groupIds 就不动群号");
    }

    @Test
    void batchUpdateGroupIdsOverwritesAndClears() {
        CustomReplyBatchUpdateReq request = new CustomReplyBatchUpdateReq();
        request.setRegexList(List.of("^你好$"));
        request.setGroupIds("888,999");

        assertEquals(3, service.batchUpdate(request));

        CustomReplyGroupDetail detail = service.groupDetail("^你好$");
        for (CustomReplySqlite row : detail.getRecords()) {
            assertEquals("888,999", row.getGroupIds(), "整组指定群要覆盖原先各条不同的群号");
            assertEquals("text", row.getCqType(), "群号之外不受影响");
        }
        assertEquals(List.of("你也好", "好呀", "在的"),
                detail.getRecords().stream().map(CustomReplySqlite::getReply).toList());

        CustomReplyBatchUpdateReq clear = new CustomReplyBatchUpdateReq();
        clear.setRegexList(List.of("^你好$"));
        clear.setGroupIds(CustomReplyBatchUpdateReq.GROUP_IDS_ALL);
        assertEquals(3, service.batchUpdate(clear));

        for (CustomReplySqlite row : service.groupDetail("^你好$").getRecords()) {
            assertNull(row.getGroupIds(), "all 表示不限群，落库为 null");
        }
    }

    @Test
    void batchUpdateStatusOnly() {
        CustomReplyBatchUpdateReq request = new CustomReplyBatchUpdateReq();
        request.setRegexList(List.of("^抽奖$"));
        request.setDeleted(0);

        assertEquals(2, service.batchUpdate(request));

        // 整组重新启用：两个字段都要跟着变，回复内容不受影响
        CustomReplyGroup group = group("^抽奖$");
        assertEquals(2, group.getEnabledCount());
        assertEquals(2, group.getReplyCount());
    }

    @Test
    void batchUpdateWithoutAnyFieldChangesNothing() {
        CustomReplyBatchUpdateReq request = new CustomReplyBatchUpdateReq();
        request.setRegexList(List.of("^你好$"));

        assertEquals(0, service.batchUpdate(request), "三项都不给就是不修改");
    }

    @Test
    void deleteGroupsRemovesWholeGroup() {
        assertEquals(2, service.deleteGroups(List.of("^抽奖$")));

        assertEquals(List.of("^你好$", "^图片$", "^坏词$"),
                service.searchGroups(new CustomReplyGroupQueryReq()).getRecords().stream()
                        .map(CustomReplyGroup::getRegex).toList());
    }

    @Test
    void statsAggregatesByRegex() {
        CustomReplyStats stats = service.stats();

        assertEquals(4, stats.getRegexTotal());
        assertEquals(7, stats.getReplyTotal());
        assertEquals(4, stats.getEnabledReplyTotal());
        assertEquals(3, stats.getEnabledRegexTotal(), "至少一条启用的正则：你好/图片/坏词");
        assertEquals(2, stats.getAllEnabledRegexTotal(), "整组全启用：图片/坏词");
        assertEquals(1, stats.getAllDisabledRegexTotal(), "整组全禁用：抽奖");
        assertEquals(1, stats.getMixedRegexTotal(), "只有 ^你好$ 是混合配置");
    }

    @Test
    void statsOnEmptyTableAreZeros() {
        mapper.delete(null);

        CustomReplyStats stats = service.stats();

        assertEquals(0, stats.getRegexTotal());
        assertEquals(0, stats.getReplyTotal());
        assertEquals(0, stats.getAllEnabledRegexTotal());
        assertEquals(0, stats.getMixedRegexTotal());
    }

    private List<String> regexesWithStatus(String status) {
        CustomReplyGroupQueryReq request = new CustomReplyGroupQueryReq();
        request.setStatus(status);
        return service.searchGroups(request).getRecords().stream().map(CustomReplyGroup::getRegex).toList();
    }

    private CustomReplyGroup group(String regex) {
        return service.searchGroups(new CustomReplyGroupQueryReq()).getRecords().stream()
                .filter(item -> regex.equals(item.getRegex()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("分组不存在：" + regex));
    }

    private void insert(String regex, String reply, String cqType, String messageType,
                        String atBotMode, String groupIds, int deleted) {
        CustomReplySqlite row = new CustomReplySqlite();
        row.setRegex(regex);
        row.setReply(reply);
        row.setCqType(cqType);
        row.setMessageType(messageType);
        row.setAtBotMode(atBotMode);
        row.setGroupIds(groupIds);
        row.setDeleted(deleted);
        mapper.insert(row);
    }
}
