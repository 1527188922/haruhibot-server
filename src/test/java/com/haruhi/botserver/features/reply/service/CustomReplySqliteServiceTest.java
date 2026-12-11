package com.haruhi.botserver.features.reply.service;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.features.reply.handler.CustomReplyHandler;
import com.haruhi.botserver.features.reply.model.CustomReplyQueryReq;
import com.haruhi.botserver.features.reply.persistence.entity.CustomReplySqlite;
import com.haruhi.botserver.features.reply.persistence.mapper.CustomReplySqliteMapper;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自定义回复管理端查询的真实数据库测试（内存SQLite + 真实Mapper）。
 * <p>
 * 覆盖点：分页与排序、同一 regex 的"随机回复组"条数、cq_type/at_bot_mode 空值按默认值参与筛选、
 * 以及缓存"覆盖式重建"（数据删空后缓存必须跟着空）。
 */
class CustomReplySqliteServiceTest {

    private SqlSession session;
    private CustomReplySqliteServiceImpl service;
    private CustomReplySqliteMapper mapper;

    @BeforeEach
    void openDatabase() throws Exception {
        MybatisConfiguration config = new MybatisConfiguration();
        config.setEnvironment(new Environment("test", new JdbcTransactionFactory(),
                new UnpooledDataSource("org.sqlite.JDBC", "jdbc:sqlite::memory:", null)));
        config.addMapper(CustomReplySqliteMapper.class);
        MybatisPlusInterceptor pagination = new MybatisPlusInterceptor();
        pagination.addInnerInterceptor(new PaginationInnerInterceptor(DbType.SQLITE));
        config.addInterceptor(pagination);
        session = new MybatisSqlSessionFactoryBuilder().build(config).openSession(true);

        try (var statement = session.getConnection().createStatement()) {
            // 必须与 SqliteDatabaseInitMapper.xml 的 createCustomReply 完全一致
            statement.execute("CREATE TABLE t_custom_reply ("
                    + "`id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, `regex` TEXT NOT NULL, `reply` TEXT,"
                    + "`deleted` INTEGER NOT NULL DEFAULT 0, `is_text` INTEGER NOT NULL DEFAULT 1,"
                    + "`relative_path` TEXT, `cq_type` TEXT, `url` TEXT, `group_ids` TEXT, `message_type` TEXT,"
                    + "`at_bot_mode` TEXT NOT NULL DEFAULT 'required')");
        }

        mapper = session.getMapper(CustomReplySqliteMapper.class);
        service = new CustomReplySqliteServiceImpl();
        Field field = ServiceImpl.class.getDeclaredField("baseMapper");
        field.setAccessible(true);
        field.set(service, mapper);

        // 老数据：文本回复没有写 cq_type / at_bot_mode
        insert("^你好$", "你也好", null, null, null, null, 0);
        // 同一个 regex 的第二条（随机回复组）
        insert("^你好$", "好呀", "text", null, null, "optional", 0);
        insert("^图片$", null, "image", "img/a.png", null, "required", 0);
        // 空串也算"没写"
        insert("^坏词$", "不许说", "", null, null, "forbidden", 0);
        // deleted=1 现在是"禁用"：仍要在列表里看得见，但不进缓存、不参与随机组
        insert("^已禁用$", "不会发", "text", null, null, "required", 1);
    }

    @AfterEach
    void closeDatabase() {
        CustomReplyHandler.clearCache();
        if (session != null) {
            session.close();
        }
    }

    @Test
    void listAllRowsOrderedByRegexAndFilledGroupCount() {
        IPage<CustomReplySqlite> page = service.search(new CustomReplyQueryReq());

        assertEquals(5, page.getTotal(), "禁用的数据也要出现在列表里，才能改回启用");
        List<CustomReplySqlite> records = page.getRecords();
        assertEquals(List.of("^你好$", "^你好$", "^图片$", "^坏词$", "^已禁用$"),
                records.stream().map(CustomReplySqlite::getRegex).toList(), "同一个 regex 要排在一起");

        assertEquals(2, records.get(0).getGroupCount(), "同一 regex 有两条随机回复");
        assertEquals(2, records.get(1).getGroupCount());
        assertEquals(1, records.get(2).getGroupCount());
        assertEquals(1, records.get(3).getGroupCount());
        assertEquals(0, records.get(4).getGroupCount(), "禁用的数据不计入随机组");
    }

    @Test
    void filterByStatus() {
        CustomReplyQueryReq enabledOnly = new CustomReplyQueryReq();
        enabledOnly.setDeleted(0);
        assertEquals(4, service.search(enabledOnly).getTotal());

        CustomReplyQueryReq disabledOnly = new CustomReplyQueryReq();
        disabledOnly.setDeleted(1);
        List<CustomReplySqlite> records = service.search(disabledOnly).getRecords();
        assertEquals(1, records.size());
        assertEquals("^已禁用$", records.get(0).getRegex());
    }

    @Test
    void filterByTextIncludesRowsWithoutCqType() {
        CustomReplyQueryReq request = new CustomReplyQueryReq();
        request.setCqType("text");

        List<CustomReplySqlite> records = service.search(request).getRecords();

        assertEquals(4, records.size(), "cq_type 为空/空串的老数据都要算作文本");
        assertTrue(records.stream().allMatch(row -> row.getCqType() == null
                || row.getCqType().isEmpty()
                || "text".equals(row.getCqType())));
    }

    @Test
    void filterByRequiredIncludesRowsWithoutAtBotMode() {
        CustomReplyQueryReq request = new CustomReplyQueryReq();
        request.setAtBotMode("required");

        List<CustomReplySqlite> records = service.search(request).getRecords();

        assertEquals(3, records.size(), "at_bot_mode 为空的老数据等价于 required");
    }

    @Test
    void loadToCacheRebuildsSnapshotInsteadOfMerging() throws Exception {
        service.loadToCache();
        assertEquals(3, cacheSnapshot().size(), "3 个 regex 分组");
        assertTrue(!cacheSnapshot().containsKey("^已禁用$"), "禁用的数据不能进缓存");

        mapper.delete(null);
        service.loadToCache();

        assertTrue(cacheSnapshot().isEmpty(), "数据删空后缓存必须跟着空，不能残留老数据");
    }

    @SuppressWarnings("unchecked")
    private Map<String, List<CustomReplySqlite>> cacheSnapshot() throws Exception {
        Field field = CustomReplyHandler.class.getDeclaredField("cache");
        field.setAccessible(true);
        return (Map<String, List<CustomReplySqlite>>) field.get(null);
    }

    private void insert(String regex, String reply, String cqType, String relativePath, String url,
                        String atBotMode, int deleted) {
        CustomReplySqlite row = new CustomReplySqlite();
        row.setRegex(regex);
        row.setReply(reply);
        row.setCqType(cqType);
        row.setRelativePath(relativePath);
        row.setUrl(url);
        row.setAtBotMode(atBotMode);
        row.setDeleted(deleted);
        mapper.insert(row);
    }
}
