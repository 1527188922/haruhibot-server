package com.haruhi.botserver.features.reply.controller;

import com.haruhi.botserver.features.reply.handler.CustomReplyHandler;
import com.haruhi.botserver.features.reply.service.CustomReplySqliteServiceImpl;
import com.haruhi.botserver.features.reply.support.CustomReplyFileStore;
import com.haruhi.botserver.features.reply.support.CustomReplyTestDb;
import com.haruhi.botserver.shared.util.FileUtil;
import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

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
    void openDatabase() {
        session = CustomReplyTestDb.openSession();
        CustomReplySqliteServiceImpl service = CustomReplyTestDb.newService(session);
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

    /**
     * 正则视图：total 是正则数（2 个），不是回复条数（3 条）
     */
    @Test
    void groupSearchReturnsRegexGroupsNotReplyRows() throws Exception {
        addText("^组$", "a");
        addText("^组$", "b");
        addText("^另一个$", "c");

        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2));

        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"组\"}"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].regex").value("^组$"))
                .andExpect(jsonPath("$.data.records[0].replyCount").value(2))
                .andExpect(jsonPath("$.data.records[0].enabledCount").value(2))
                .andExpect(jsonPath("$.data.records[0].mixed").value(false));

        // 大小写归一：库里存的是枚举名（小写）
        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{\"cqType\":\"TEXT\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void groupSearchRejectsUnknownEnumValues() throws Exception {
        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{\"status\":\"whatever\"}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("组状态")));

        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{\"orderBy\":\"id\"}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("排序方式")));

        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{\"atBotMode\":\"sometimes\"}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("触发@模式")));
    }

    @Test
    void groupDetailReturnsAllRepliesIncludingDisabled() throws Exception {
        addText("^明细$", "a");
        addText("^明细$", "b");
        updateStatus(firstIdOf("^明细$"), 1);

        mvc.perform(post("/api/customReply/groupDetail").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^明细$\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.truncated").value(false))
                .andExpect(jsonPath("$.data.records.length()").value(2))
                .andExpect(jsonPath("$.data.records[0].deleted").value(1));

        mvc.perform(post("/api/customReply/groupDetail").contentType("application/json;charset=UTF-8")
                        .content("{}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("缺少参数")));
    }

    /**
     * 正则统一小写保存：handler 匹配前会把消息转小写，大写字母永远命中不了，
     * 所以新增/修改都要归一，同时搜索关键字大小写都能命中
     */
    @Test
    void regexIsNormalizedToLowerCase() throws Exception {
        mvc.perform(multipart("/api/customReply/add").param("regex", "^HeLLo$").param("reply", "hi"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.regex").value("^hello$"));

        String id = firstIdOf("^hello$");
        mvc.perform(multipart("/api/customReply/update")
                        .param("id", id).param("regex", "^HeLLo$").param("reply", "改一下"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.regex").value("^hello$"));

        // 关键字用大写也能搜到（SQL 里两边都 LOWER）
        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"HELLO\"}"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].regex").value("^hello$"));
    }

    /**
     * atAny 是新加的第 4 种取值：大小写不敏感地归一成枚举名再落库，
     * 否则库里会出现 {@code atany}，和枚举名对不上。
     */
    @Test
    void atAnyModeIsAcceptedAndCanonicalized() throws Exception {
        mvc.perform(multipart("/api/customReply/add")
                        .param("regex", "^捏$").param("cqType", "image")
                        .param("relativePath", "face_nie_1.gif").param("messageType", "group")
                        .param("atBotMode", "ATANY"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.atBotMode").value("atAny"));

        String id = firstIdOf("^捏$");
        mvc.perform(multipart("/api/customReply/update")
                        .param("id", id).param("regex", "^捏$").param("cqType", "image")
                        .param("relativePath", "face_nie_1.gif").param("messageType", "group")
                        .param("atBotMode", "atany"))
                .andExpect(jsonPath("$.data.atBotMode").value("atAny"));

        // 筛选同样按枚举名归一，大写也能查到
        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{\"atBotMode\":\"ATANY\"}"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].atBotModes[0]").value("atAny"));

        // 非法取值仍然拒绝
        mvc.perform(multipart("/api/customReply/add")
                        .param("regex", "^非法$").param("reply", "x").param("atBotMode", "any"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("触发@模式")));
    }

    /**
     * 整组修改：四项（触发范围 / @机器人 / 状态 / 指定群）都能改到全组，且碰不到回复内容与消息类型
     */
    @Test
    void batchUpdateChangesWholeGroupButNotReplyContent() throws Exception {
        addText("^批量$", "原样保留");
        addText("^批量$", "第二条");
        updateStatus(firstIdOf("^批量$"), 1);

        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^批量$\"],\"messageType\":\"group\","
                                + "\"atBotMode\":\"forbidden\",\"deleted\":0,"
                                + "\"groupIds\":\" 888, 999 ,888 \",\"reply\":\"想偷偷改内容\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message", containsString("已生效")))
                .andExpect(jsonPath("$.data").value(2));

        mvc.perform(post("/api/customReply/groupDetail").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^批量$\"}"))
                .andExpect(jsonPath("$.data.records[0].reply").value("原样保留"))
                .andExpect(jsonPath("$.data.records[0].cqType").value("text"))
                .andExpect(jsonPath("$.data.records[0].messageType").value("group"))
                .andExpect(jsonPath("$.data.records[0].atBotMode").value("forbidden"))
                .andExpect(jsonPath("$.data.records[0].deleted").value(0))
                // 群号要归一：去空格、去重、按输入顺序
                .andExpect(jsonPath("$.data.records[0].groupIds").value("888,999"))
                .andExpect(jsonPath("$.data.records[1].groupIds").value("888,999"))
                .andExpect(jsonPath("$.data.records[1].deleted").value(0));
    }

    /**
     * 群号的三种写法：不传=不修改、all=清空、仅私聊时强制清空
     */
    @Test
    void batchUpdateGroupIdsSupportClearAndPrivateScope() throws Exception {
        addText("^群号$", "a");
        mvc.perform(multipart("/api/customReply/add").param("regex", "^群号$")
                        .param("reply", "b").param("groupIds", "123"))
                .andExpect(jsonPath("$.code").value(200));

        // 只改状态，群号保持原样
        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^群号$\"],\"deleted\":0}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(post("/api/customReply/groupDetail").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^群号$\"}"))
                .andExpect(jsonPath("$.data.records[0].groupIds").value(nullValue()))
                .andExpect(jsonPath("$.data.records[1].groupIds").value("123"));

        // all = 清空成不限群
        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^群号$\"],\"groupIds\":\"ALL\"}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(post("/api/customReply/groupDetail").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^群号$\"}"))
                .andExpect(jsonPath("$.data.records[1].groupIds").value(nullValue()));

        // 指定群 + 仅私聊：群号无意义，一并清空
        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^群号$\"],\"messageType\":\"private\",\"groupIds\":\"456\"}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(post("/api/customReply/groupDetail").contentType("application/json;charset=UTF-8")
                        .content("{\"regex\":\"^群号$\"}"))
                .andExpect(jsonPath("$.data.records[0].messageType").value("private"))
                .andExpect(jsonPath("$.data.records[0].groupIds").value(nullValue()));
    }

    @Test
    void batchUpdateValidatesInput() throws Exception {
        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[],\"deleted\":0}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("缺少参数")));

        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^没有这个$\"]}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("至少指定一项")));

        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^没有这个$\"],\"deleted\":2}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("状态只能是")));

        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^没有这个$\"],\"messageType\":\"somewhere\"}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("触发范围")));

        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^没有这个$\"],\"groupIds\":\"888,abc\"}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("群号只能是数字")));

        mvc.perform(post("/api/customReply/batchUpdate").contentType("application/json;charset=UTF-8")
                        .content("{\"regexList\":[\"^没有这个$\"],\"deleted\":0}"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("没有数据被修改")));
    }

    @Test
    void deleteGroupsRemovesEveryReplyOfRegex() throws Exception {
        addText("^整组删$", "a");
        addText("^整组删$", "b");
        addText("^留着$", "c");

        mvc.perform(post("/api/customReply/deleteGroups").contentType("application/json;charset=UTF-8")
                        .content("[\"^整组删$\"]"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message", containsString("删除完成")))
                .andExpect(jsonPath("$.data").value(2));

        mvc.perform(post("/api/customReply/groupSearch").contentType("application/json;charset=UTF-8")
                        .content("{}"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].regex").value("^留着$"));

        mvc.perform(post("/api/customReply/deleteGroups").contentType("application/json;charset=UTF-8")
                        .content("[]"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", containsString("缺少参数")));
    }

    @Test
    void statsCountsRegexesRepliesAndStatus() throws Exception {
        addText("^统计$", "a");
        addText("^统计$", "b");
        addText("^统计2$", "c");
        updateStatus(firstIdOf("^统计2$"), 1);

        mvc.perform(post("/api/customReply/stats"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.regexTotal").value(2))
                .andExpect(jsonPath("$.data.replyTotal").value(3))
                .andExpect(jsonPath("$.data.enabledReplyTotal").value(2))
                .andExpect(jsonPath("$.data.allEnabledRegexTotal").value(1))
                .andExpect(jsonPath("$.data.allDisabledRegexTotal").value(1));
    }

    private void addText(String regex, String reply) throws Exception {
        mvc.perform(multipart("/api/customReply/add").param("regex", regex).param("reply", reply))
                .andExpect(jsonPath("$.code").value(200));
    }

    private void updateStatus(String id, int deleted) throws Exception {
        mvc.perform(post("/api/customReply/updateStatus")
                        .contentType("application/json;charset=UTF-8")
                        .content("{\"id\":" + id + ",\"deleted\":" + deleted + "}"))
                .andExpect(jsonPath("$.code").value(200));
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
