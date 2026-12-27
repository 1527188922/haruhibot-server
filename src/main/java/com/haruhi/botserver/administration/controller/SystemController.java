package com.haruhi.botserver.administration.controller;

import com.haruhi.botserver.configuration.metadata.ConfigKey;
import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.infrastructure.cache.SqlCacheStore;

import cn.hutool.core.io.LineHandler;
import cn.hutool.core.io.file.Tailer;
import cn.hutool.core.text.StrFormatter;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.TypeReference;
import com.haruhi.botserver.shared.annotation.IgnoreAuthentication;
import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.shared.constant.RootTypeEnum;
import com.haruhi.botserver.infrastructure.persistence.SqlTypeEnum;
import com.haruhi.botserver.administration.model.SqlExecuteResult;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.haruhi.botserver.administration.persistence.entity.SystemLogSqlite;
import com.haruhi.botserver.administration.service.EnumService;
import com.haruhi.botserver.administration.service.SqliteDatabaseService;
import com.haruhi.botserver.administration.service.SystemLogSqliteService;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.administration.model.BotInfoResp;
import com.haruhi.botserver.administration.model.RecentErrorLogResp;
import com.haruhi.botserver.administration.model.BotOnlineRecordQueryReq;
import com.haruhi.botserver.administration.model.BotOnlineRecordResp;
import com.haruhi.botserver.administration.model.BotWebSocketInfo;
import com.haruhi.botserver.administration.persistence.entity.BotOnlineRecordSqlite;
import com.haruhi.botserver.administration.service.BotOnlineRecordService;
import com.haruhi.botserver.shared.model.CodeNameResp;
import com.haruhi.botserver.administration.model.ContentFileNode;
import com.haruhi.botserver.administration.model.DatabaseInfoNode;
import com.haruhi.botserver.administration.model.ExportDatabaseReq;
import com.haruhi.botserver.administration.model.FileNode;
import com.haruhi.botserver.shared.model.HttpResp;
import com.haruhi.botserver.administration.model.SystemLogQueryReq;
import com.haruhi.botserver.integration.onebot.model.RequestBox;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.shared.error.BusinessException;
import com.haruhi.botserver.administration.service.SystemService;
import com.haruhi.botserver.shared.util.ImageUtil;
import com.haruhi.botserver.shared.util.IdUtil;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.bot.session.Bot;
import com.haruhi.botserver.bot.session.BotContainer;
import com.haruhi.botserver.integration.onebot.websocket.BotWsHandler;
import lombok.extern.slf4j.Slf4j;
import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

@RestController
@Slf4j
@RequestMapping(SysConstants.CONTEXT_PATH+"/sys")
public class SystemController {

    @Autowired
    private SystemService systemService;

    @Autowired
    private BotWsHandler botWsHandler;
    @Autowired
    private SqliteDatabaseService sqliteDatabaseService;
    @Autowired
    private SqlCacheStore sqlCacheStore;
    @Autowired
    private SystemLogSqliteService systemLogSqliteService;
    @Autowired
    private EnumService enumService;
    @Autowired
    private BotOnlineRecordService botOnlineRecordService;


    @IgnoreAuthentication
    @PostMapping("/bot/action/{action}")
    public HttpResp sendMessage(@RequestBody Object params,
                                @RequestParam(value = "botId",required = false) Long botId,
                                @RequestParam(value = "async",required = false) String async,
                                @RequestParam(value = "echo",required = false) String echo,
                                @RequestParam(value = "timeout",required = false,defaultValue = "10000") Long timeout,
                                @PathVariable(value = "action") String action) {
        RequestBox<Object> request = new RequestBox<>();
        request.setAction(action);
        request.setParams(params);
        request.setEcho(echo);

        Bot bot = null;
        if (Objects.isNull(botId)) {
            bot = BotContainer.getBotFirst();
        }else{
            bot = BotContainer.getBotById(botId);
        }
        if (bot == null) {
            return HttpResp.fail("无连接",null);
        }
        if("1".equals(async)){
            // 异步发送
            request.setEcho(null);
            bot.sendMessage(JSONObject.toJSONString(request));
            return HttpResp.success("已发送",null);
        }

        try {
            request.setEcho(StringUtils.isNotBlank(request.getEcho()) ? request.getEcho() : IdUtil.uuid());
            SyncResponse<Object> syncResponse = bot.sendSyncRequest(JSONObject.toJSONString(request),request.getEcho(), timeout, new TypeReference<SyncResponse<Object>>() {
            });
            return HttpResp.success("发送成功",syncResponse);
        } catch (Exception e) {
            return HttpResp.fail("发送异常",e.getMessage());
        }

    }

    @IgnoreAuthentication
    @RequestMapping(value = "/bot/restart",method = {RequestMethod.POST,RequestMethod.GET})
    public HttpResp restartBot() {
        try {
            systemService.restartBot();
            return HttpResp.success("重启命令已执行",null);
        }catch (BusinessException e){
            return HttpResp.fail(e.getErrorMsg(),null);
        }
    }

    /**
     * 找出父级路径下的所有文件和目录
     * @param request {parentPath}
     * @return
     */
    @PostMapping("/file/nodes")
    public HttpResp fileNodes(@RequestBody FileNode request,@RequestParam String rootType) {
        String rootDir = systemService.calcRootPath(rootType);

        String parentPath = request.getAbsolutePath();
        if (StringUtils.isBlank(parentPath)) {
            parentPath = rootDir;
        }

        try {
            Map<String, Object> map = new HashMap<>();
            map.put("rootDir", rootDir);
            map.put("rootDirTotalSize", systemService.calcRootSize(rootType));
            List<FileNode> nodes = systemService.findNodesByParentPath(parentPath,rootType);
            map.put("nodes", nodes);
            return HttpResp.success(map);
        }catch (Exception e) {
            log.error("获取fileNodes异常 ：{}",parentPath, e);
            return HttpResp.fail(e.getMessage(),null);
        }
    }

    @PostMapping("/file/readContent")
    public HttpResp<String> readFileContent(@RequestBody FileNode request) {
        String path = request.getAbsolutePath();//绝对路径
        if (StringUtils.isBlank(path)) {
            return HttpResp.fail("缺少文件路径","");
        }
        return HttpResp.success(systemService.readFileContent(path));
    }

    @PostMapping("/file/delete")
    public HttpResp<String> deleteFile(@RequestBody FileNode request,
                                       @RequestParam String rootType,
                                       @RequestParam String password) {
        String loginUserPassword = Configs.getStrStrict(ConfigKey.WEBUI_LOGIN_PASSWORD, null);
        if (!Objects.equals(loginUserPassword, password)) {
            return HttpResp.fail("密码错误",null);
        }
        String path = request.getAbsolutePath();//绝对路径
        if (StringUtils.isBlank(path)) {
            return HttpResp.fail("缺少路径",null);
        }

        if (!RootTypeEnum.BOT_TOOT.getType().equals(rootType)
                || !path.startsWith(FileUtil.getAppDir())) {
            return HttpResp.fail("禁止删除",null);
        }
        boolean delete = cn.hutool.core.io.FileUtil.del(new File(path));
        if (delete) {
            return HttpResp.success("删除成功",null);
        }
        return HttpResp.fail("删除失败",null);
    }

    @IgnoreAuthentication
    @GetMapping("/file/download")
    public void downloadFile(@RequestParam String path, HttpServletResponse response) {
        if (StringUtils.isBlank(path)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setHeader("content-Type", "application/json; charset=utf-8");
            try (ServletOutputStream outputStream = response.getOutputStream()){
                outputStream.write(JSONObject.toJSONString(HttpResp.fail("参数错误",null)).getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {  }
            return;
        }
        File file = new File(path);
        if(!file.exists() || !file.isFile()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            response.setHeader("content-Type", "application/json; charset=utf-8");
            try (ServletOutputStream outputStream = response.getOutputStream()){
                outputStream.write(JSONObject.toJSONString(HttpResp.fail("文件不存在",path)).getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) { }
            return;
        }

        try (ServletOutputStream outputStream = response.getOutputStream()) {
            response.setCharacterEncoding("UTF-8");
            response.setHeader("content-Type", "*");
            response.setHeader("content-disposition", "attachment;filename=" + URLEncoder.encode(file.getName(), StandardCharsets.UTF_8));
            response.setHeader("access-control-expose-headers", "*");
            response.setHeader("overwrite-response-data", "true");
            response.setContentType("application/octet-stream;charset=UTF-8");
            response.setContentLength((int) file.length());
            // 分片读写：客户端挂起/取消下载时不会一直占着这个文件（否则文件管理器里删不掉）
            FileUtil.copyToStream(file, 0, file.length(), outputStream);
        } catch (Exception e) {
            log.error("下载文件异常",e);
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * 内容写入文件
     * 不存在文件则创建
     * @param request
     * @return
     */
    @PostMapping("/file/save")
    public HttpResp<String> saveFile(@RequestBody ContentFileNode request) {
        try {
            FileUtil.writeText(new File(request.getAbsolutePath()), request.getContent());
            return HttpResp.success("保存成功",null);
        } catch (IOException e) {
            log.error("保存异常",e);
            return HttpResp.success("保存异常："+e.getMessage(),null);
        }
    }

    @GetMapping("/botws/info")
    public HttpResp<BotWebSocketInfo> botWebSocketInfo() {

        return HttpResp.success(systemService.getBotWebSocketInfo());
    }

    /**
     * 系统CPU、内存占用
     */
    @GetMapping("/system/usage")
    public HttpResp<Map<String, Object>> systemUsage() {
        Map<String, Object> data = new HashMap<>();
        data.put("timestamp", System.currentTimeMillis());
        double gb = 1024D * 1024D * 1024D;
        Runtime runtime = Runtime.getRuntime();
        data.put("jvmMemUsed", Math.round((runtime.totalMemory() - runtime.freeMemory()) / gb * 100) / 100.0);
        data.put("jvmMemMax", Math.round(runtime.maxMemory() / gb * 100) / 100.0);
        data.put("osName", System.getProperty("os.name"));
        data.put("osVersion", System.getProperty("os.version"));
        data.put("cpuCores", runtime.availableProcessors());
        try {
            java.lang.management.OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
            if (osBean instanceof OperatingSystemMXBean systemBean) {
                double cpuLoad = systemBean.getCpuLoad();
                if (cpuLoad >= 0 && !Double.isNaN(cpuLoad)) {
                    data.put("cpuUsage", Math.round(cpuLoad * 1000) / 10.0);
                }
                long totalMemory = systemBean.getTotalMemorySize();
                long freeMemory = systemBean.getFreeMemorySize();
                if (totalMemory > 0) {
                    data.put("memTotal", Math.round(totalMemory / gb * 100) / 100.0);
                    data.put("memUsed", Math.round((totalMemory - freeMemory) / gb * 100) / 100.0);
                }
            }
        } catch (Exception e) {
            log.warn("获取系统资源占用异常", e);
        }
        try {
            FileStore fileStore = Files.getFileStore(Paths.get(System.getProperty("user.dir")));
            long diskTotal = fileStore.getTotalSpace();
            long diskUsable = fileStore.getUsableSpace();
            if (diskTotal > 0) {
                long diskUsed = Math.max(0, diskTotal - diskUsable);
                data.put("diskTotal", Math.round(diskTotal / gb * 100) / 100.0);
                data.put("diskUsed", Math.round(diskUsed / gb * 100) / 100.0);
            }
        } catch (Exception e) {
            log.warn("获取磁盘占用异常", e);
        }
        return HttpResp.success(data);
    }

    /**
     * 当前ws连接中的机器人列表
     */
    @PostMapping("/bot/list")
    public HttpResp<List<BotInfoResp>> botList() {
        Map<Long, BotInfoResp> map = new LinkedHashMap<>();
        for (Bot bot : BotContainer.getBots()) {
            if (Objects.isNull(bot.getId()) || map.containsKey(bot.getId())) {
                continue;
            }
            BotInfoResp resp = new BotInfoResp();
            resp.setId(bot.getId());
            resp.setName(bot.getBotName());
            resp.setAvatarUrl(ImageUtil.getAvatarUrl(bot.getId(), false));
            fillLatestOnlineRecord(resp);
            map.put(resp.getId(), resp);
        }
        return HttpResp.success(new ArrayList<>(map.values()));
    }

    /**
     * 机器人上下线记录分页查询
     */
    @PostMapping("/bot/online/search")
    public HttpResp<IPage<BotOnlineRecordResp>> searchBotOnlineRecord(@RequestBody BotOnlineRecordQueryReq request) {
        return HttpResp.success(botOnlineRecordService.search(request));
    }

    /**
     * 补充机器人最近一条上下线记录及连接时长
     * 最近记录为在线事件时，时长为已连接时长；为离线事件时，时长为上一次连接的持续时长
     */
    private void fillLatestOnlineRecord(BotInfoResp resp) {
        List<BotOnlineRecordSqlite> records;
        try {
            records = botOnlineRecordService.listLatest(resp.getId(), 2);
        } catch (Exception e) {
            log.warn("查询机器人上下线记录异常 botId:{}", resp.getId(), e);
            return;
        }
        if (records.isEmpty()) {
            return;
        }
        BotOnlineRecordSqlite latest = records.getFirst();
        boolean online = BotOnlineRecordService.isOnline(latest.getSubType());
        resp.setLastSubType(latest.getSubType());
        resp.setLastEventText(BotOnlineRecordService.eventText(latest.getSubType()));
        resp.setLastEventTime(latest.getEventTime());
        resp.setLastOnline(online);
        if (online) {
            if (latest.getEventTime() != null) {
                resp.setConnectSeconds(Math.max(0, (System.currentTimeMillis() - latest.getEventTime()) / 1000));
            }
            return;
        }
        if (records.size() > 1) {
            BotOnlineRecordSqlite previous = records.get(1);
            if (BotOnlineRecordService.isOnline(previous.getSubType())
                    && previous.getEventTime() != null && latest.getEventTime() != null) {
                resp.setConnectSeconds(Math.max(0, (latest.getEventTime() - previous.getEventTime()) / 1000));
            }
        }
    }

    @PostMapping("/botws/opt")
    public HttpResp botWebSocketOperation(@RequestParam String command) {
        if ("1".equals(command)) {
            botWsHandler.start();
            return HttpResp.success("已启动",systemService.getBotWebSocketInfo());
        }
        if ("2".equals(command)) {
            botWsHandler.stop();
            return HttpResp.success("已逻辑停止",systemService.getBotWebSocketInfo());
        }
        return HttpResp.fail("不支持的操作",null);
    }

    @PostMapping("/db/info")
    public HttpResp databaseInfo(@RequestBody(required = false) DatabaseInfoNode request) {
        return HttpResp.success(systemService.databaseInfo(request));
    }

    @GetMapping("/db/ddl")
    public HttpResp databaseDDL(@RequestParam String tableName) {
        return HttpResp.success(systemService.tableDDL(tableName));
    }

    @PostMapping("/db/execute")
    public HttpResp<List<SqlExecuteResult>> executeSql(@RequestBody Map<String,String> request) {
        String sql = request.get("sql");
        try {
            return HttpResp.success(sqliteDatabaseService.executeSql(sql));
        } catch (Exception e) {
            log.error("executeSql异常",e);
            SqlExecuteResult result = new SqlExecuteResult();
            result.setSql(sql);
            result.setType(SqlTypeEnum.ERROR.name());
            result.setErrorMessage(e.getMessage());
            return HttpResp.success(Collections.singletonList(result));
        }
    }

    @GetMapping("/db/sql")
    public HttpResp<String> getSqlCache() {
        return HttpResp.success(sqlCacheStore.get());
    }

    @PostMapping("/db/sql")
    public HttpResp<String> saveSqlCache(@RequestBody Map<String,String> request) {
        sqlCacheStore.put(request.get("sql"));
        return HttpResp.success();
    }

    @PostMapping("/db/export")
    public HttpResp<String> export(@RequestBody ExportDatabaseReq request,HttpServletResponse response) {
        String sql = request.getSql();
        SqlExecuteResult data = request.getData();
        String tableName = request.getTableName();
        String filename = null;
        if (StringUtils.isNotBlank(tableName)) {
            filename = StrFormatter.format("{}_{}.xlsx",tableName, DateTimeUtil.dateTimeFormat(new Date(), DateTimeUtil.PatternEnum.yyyyMMddHHmmss2));
        }else{
            filename = StrFormatter.format("db_export_{}.xlsx", DateTimeUtil.dateTimeFormat(new Date(), DateTimeUtil.PatternEnum.yyyyMMddHHmmss2));
        }

        String systemTempDir = FileUtil.getSystemTempDir();
        File file = new File((systemTempDir.endsWith(File.separator) ?
                systemTempDir : systemTempDir +  File.separator) + filename);
        try (FileOutputStream fileOutputStream = new FileOutputStream(file)){

            if(Objects.nonNull(data)){
                sqliteDatabaseService.exportResult(Collections.singletonList(data), fileOutputStream);
            }else{
                sqliteDatabaseService.executeAndExport(sql, fileOutputStream);
            }
            response.setHeader("content-disposition", "attachment;filename=" + URLEncoder.encode(filename, StandardCharsets.UTF_8));
            return HttpResp.success(file.getAbsolutePath());
        }catch (BusinessException e){
            return HttpResp.fail(e.getErrorMsg(),null);
        } catch (Exception e) {
            return HttpResp.fail("导出异常："+e.getMessage(),null);
        }

    }

    @PostMapping("/db/import")
    public HttpResp importData(@RequestParam MultipartFile file,@RequestParam String tableName) {
        try (InputStream inputStream = file.getInputStream()){

            sqliteDatabaseService.importData(inputStream, tableName);
            return HttpResp.success("导入成功",null);
        } catch (Exception e) {
            log.error("导入数据异常:{}",tableName,e);
            return HttpResp.fail(e.getMessage(),null);
        }
    }



    @GetMapping(value = "/log/tail", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter tailLog(@RequestParam(required = false) Integer initLine) {
        SseEmitter emitter = new SseEmitter(-1L);
        LineHandler listener = line -> {
            try {

                emitter.send(SseEmitter.event()
                        .id(IdUtil.uuid())
                        .name("log")
                        .data(HttpResp.success(line)));
            } catch (IOException e) {
                emitter.completeWithError(e);
            }
        };
        Tailer tailer = new Tailer(FileUtil.getCurrentLogFile(),
                StandardCharsets.UTF_8,
                listener,
                initLine == null ? 30 : initLine,
                10L);
        tailer.start(true);


        emitter.onCompletion(() -> {
            tailer.stop();
        });
        emitter.onTimeout(() -> {
            tailer.stop();
        });
        emitter.onError((e) -> {
            tailer.stop();
        });

        return emitter;
    }

    @PostMapping("/log/search")
    public HttpResp<IPage<SystemLogSqlite>> searchSystemLog(@RequestBody SystemLogQueryReq request) {
        return HttpResp.success(systemLogSqliteService.search(request));
    }

    /**
     * 近24小时 ERROR 级别日志总数及最近10条
     */
    @GetMapping("/log/error/recent")
    public HttpResp<RecentErrorLogResp> recentErrorLogs() {
        return HttpResp.success(systemLogSqliteService.recentErrorLogs());
    }

    @GetMapping("/enum/list")
    public HttpResp<List<CodeNameResp>> enumList(@RequestParam String enumName) {
        try {
            return HttpResp.success(enumService.list(enumName));
        } catch (IllegalArgumentException e) {
            return HttpResp.fail(e.getMessage(), Collections.emptyList());
        }
    }

}
