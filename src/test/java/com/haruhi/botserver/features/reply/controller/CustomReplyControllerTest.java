package com.haruhi.botserver.features.reply.controller;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.haruhi.botserver.features.reply.handler.CustomReplyHandler;
import com.haruhi.botserver.features.reply.persistence.mapper.CustomReplySqliteMapper;
import com.haruhi.botserver.features.reply.service.CustomReplySqliteServiceImpl;
import com.haruhi.botserver.features.reply.support.CustomReplyFileStore;
import com.haruhi.botserver.shared.util.FileUtil;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 自定义回复管理端 HTTP 接口测试（真实Mapper + 内存SQLite，MockMvc standalone）。
 * <p>
 * 覆盖点：新增/修改的字段校验与归一化、文件上传落盘、保存后立即生效（缓存重建）、
 * 以及"切换消息类型后无关字段被清空"（update 必须显式 set，不能用 updateById）。
 */
class CustomReplyControllerTest {

    private SqlSession session;
    private MockMvc mvc;
    /**
     * 测试期间落盘的文件，结束后删掉，避免污染 target/classes/customReply
     */
    private final List<Path> createdFiles = new ArrayList<>();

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
            statement.execute("CREATE TABLE t_custom_reply ("
                    + "`id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, `regex` TEXT NOT NULL, `reply` TEXT,"
                    + "`deleted` INTEGER NOT NULL DEFAULT 0, `is_text` INTEGER NOT NULL DEFAULT 1,"
                    + "`relative_path` TEXT, `cq_type` TEXT, `url` TEXT, `group_ids` TEXT, `message_type` TEXT,"
                    + "`at_bot_mode` TEXT NOT NULL DEFAULT 'required')");
        }

        CustomReplySqliteServiceImpl service = new CustomReplySqliteServiceImpl();
        Field field = ServiceImpl.class.getDeclaredField("baseMapper");
        field.setAccessible(true);
        field.set(service, session.getMapper(CustomReplySqliteMapper.class));
        mvc = MockMvcBuilders.standaloneSetup(new CustomReplyController(service, new CustomReplyFileStore())).build();
    }

    @AfterEach
    void closeDatabase() throws Exception {
        CustomReplyHandler.clearCache();
        if (session != null) {
            session.close();
        }
        for (Path file : createdFiles) {
            Files.deleteIfExists(file);
        }
        createdFiles.clear();
    }

    @Test
    void addTextReplyTakesEffectImmediately() throws Exception {
        mvc.perform(multipart("/api/customReply/add")
                        .param("regex", "^你好$")
                        .param("reply", "你也好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message", containsString("已生效")))
                // cq_type 为空按 text，at_bot_mode 为空按 required
                .andExpect(jsonPath("$.data.cqType").value("text"))
                .andExpect(jsonPath("$.data.atBotMode").value("required"))
                // 新增默认启用
                .andExpect(jsonPath("$.data.deleted").value(0));
    }

    @Test
    void addRejectsInvalidRegexAndEmptyReply() throws Exception {
        mvc.perform(multipart("/api/customReply/add").param("regex", "(").param("reply", "x"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("正则表达式不合法")));

        mvc.perform(multipart("/api/customReply/add").param("regex", "^a$").param("reply", "  "))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("回复内容不能为空")));

        mvc.perform(multipart("/api/customReply/add")
                        .param("regex", "^a$").param("cqType", "music").param("reply", "x"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("消息类型只支持")));
    }

    @Test
    void mediaReplyRequiresFileAndDropsReplyText() throws Exception {
        mvc.perform(multipart("/api/customReply/add")
                        .param("regex", "^图$").param("cqType", "image").param("reply", "不该保留"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("请上传文件")));

        mvc.perform(multipart("/api/customReply/add")
                        .param("regex", "^图$").param("cqType", "image")
                        .param("reply", "不该保留").param("relativePath", "img/a.png"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.reply").value(nullValue()))
                .andExpect(jsonPath("$.data.relativePath").value("img/a.png"));
    }

    @Test
    void groupIdsAreTrimmedAndDeduplicated() throws Exception {
        mvc.perform(multipart("/api/customReply/add")
                        .param("regex", "^群$").param("reply", "x").param("messageType", "group")
                        .param("groupIds", " 123, 123 ,456 "))
                .andExpect(jsonPath("$.data.groupIds").value("123,456"));
    }

    @Test
    void updateClearsFieldsThatDoNotBelongToTheNewType() throws Exception {
        mvc.perform(multipart("/api/customReply/add")
                .param("regex", "^切换$").param("cqType", "image")
                .param("relativePath", "img/a.png").param("url", "http://example.com/a.png"));

        String id = firstIdOf("^切换$");

        // 类型改成 text 后，文件字段必须被真正清掉（updateById 会因为 null 跳过而写不进去）
        mvc.perform(multipart("/api/customReply/update")
                        .param("id", id).param("regex", "^切换$").param("cqType", "text")
                        .param("reply", "现在是文本"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.relativePath").value(nullValue()))
                .andExpect(jsonPath("$.data.url").value(nullValue()));

        mvc.perform(post("/api/customReply/search").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^切换$\",\"currentPage\":1,\"pageSize\":10}"))
                .andExpect(jsonPath("$.data.records[0].cqType").value("text"))
                .andExpect(jsonPath("$.data.records[0].reply").value("现在是文本"))
                .andExpect(jsonPath("$.data.records[0].relativePath").value(nullValue()))
                .andExpect(jsonPath("$.data.records[0].url").value(nullValue()));
    }

    /**
     * 启用/禁用（deleted 复用为状态开关，0 启用 / 1 禁用）：
     * 记录本身还在，只是不参与匹配；编辑一条禁用的记录也不能把它顺手改回启用
     */
    @Test
    void toggleStatusKeepsRowAndSurvivesUpdate() throws Exception {
        mvc.perform(multipart("/api/customReply/add").param("regex", "^停用$").param("reply", "x"))
                .andExpect(jsonPath("$.data.deleted").value(0));

        String id = firstIdOf("^停用$");

        mvc.perform(post("/api/customReply/updateStatus")
                        .contentType("application/json;charset=UTF-8")
                        .content("{\"id\":" + id + ",\"deleted\":1}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message", containsString("禁用成功")));

        mvc.perform(post("/api/customReply/search").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^停用$\",\"currentPage\":1,\"pageSize\":10}"))
                .andExpect(jsonPath("$.data.records[0].deleted").value(1))
                .andExpect(jsonPath("$.data.records[0].groupCount").value(0));

        mvc.perform(multipart("/api/customReply/update")
                        .param("id", id).param("regex", "^停用$").param("reply", "改个内容"))
                .andExpect(jsonPath("$.code").value(200));

        mvc.perform(post("/api/customReply/search").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^停用$\",\"currentPage\":1,\"pageSize\":10}"))
                .andExpect(jsonPath("$.data.records[0].reply").value("改个内容"))
                .andExpect(jsonPath("$.data.records[0].deleted").value(1));

        // 取值只能是 0/1
        mvc.perform(post("/api/customReply/updateStatus")
                        .contentType("application/json;charset=UTF-8")
                        .content("{\"id\":" + id + ",\"deleted\":2}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("状态只能是")));
    }

    /**
     * 上传图片：直接落到 customReply/ 下，库里存相对路径，url/reply 被清空
     */
    @Test
    void addImageStoresUploadedFileAndReturnsRelativePath() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "猫猫.png", "image/png",
                "fake-png-bytes".getBytes(StandardCharsets.UTF_8));

        String relativePath = com.alibaba.fastjson.JSONObject.parseObject(
                        mvc.perform(multipart("/api/customReply/add")
                                        .file(file)
                                        .param("regex", "^发图$")
                                        .param("cqType", "image")
                                        .param("url", "http://example.com/should-be-cleared.png"))
                                .andExpect(jsonPath("$.code").value(200))
                                .andExpect(jsonPath("$.data.cqType").value("image"))
                                .andExpect(jsonPath("$.data.url").value(nullValue()))
                                .andReturn().getResponse().getContentAsString())
                .getJSONObject("data").getString("relativePath");

        assertTrue(!relativePath.contains("/"), "不再按类型分子目录：" + relativePath);
        assertTrue(relativePath.endsWith(".png"), "应保留扩展名：" + relativePath);
        Path stored = Path.of(FileUtil.getCustomReplyDir(), relativePath);
        createdFiles.add(stored);
        assertTrue(Files.exists(stored), "文件应已落盘：" + stored);
    }

    /**
     * /types 只给类型与扩展名，不下发体积上限（体积超了由容器拒绝，前端不需要知道具体数值）
     */
    @Test
    void typesEndpointDescribesAcceptedFormatsOnly() throws Exception {
        mvc.perform(post("/api/customReply/types"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(4))
                .andExpect(jsonPath("$.data[0].value").value("text"))
                .andExpect(jsonPath("$.data[0].maxFileBytes").doesNotExist())
                .andExpect(jsonPath("$.data[0].maxFileLabel").doesNotExist());
    }

    /**
     * 扩展名不在白名单时直接拒绝，不落盘
     */
    @Test
    void uploadRejectsUnsupportedExtension() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "run.exe", "application/octet-stream",
                new byte[]{1, 2, 3});

        mvc.perform(multipart("/api/customReply/add").file(file)
                        .param("regex", "^坏文件$").param("cqType", "image"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("只支持")));
    }

    private String firstIdOf(String regex) throws Exception {
        String body = mvc.perform(post("/api/customReply/search")
                        .contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"" + regex + "\",\"currentPage\":1,\"pageSize\":10}"))
                .andReturn().getResponse().getContentAsString();
        return com.alibaba.fastjson.JSONObject.parseObject(body)
                .getJSONObject("data").getJSONArray("records").getJSONObject(0).getString("id");
    }
}
