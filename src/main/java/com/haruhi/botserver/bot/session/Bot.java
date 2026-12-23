package com.haruhi.botserver.bot.session;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.TypeReference;
import com.haruhi.botserver.bootstrap.SysConstants;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.integration.onebot.model.QqClientActionEnum;
import com.haruhi.botserver.integration.onebot.model.MessageTypeEnum;
import com.haruhi.botserver.integration.onebot.model.DownloadFileResp;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgParams;
import com.haruhi.botserver.integration.onebot.model.FriendInfo;
import com.haruhi.botserver.integration.onebot.model.GroupAtAllRemainInfo;
import com.haruhi.botserver.integration.onebot.model.GroupInfo;
import com.haruhi.botserver.integration.onebot.model.GroupMember;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.Params;
import com.haruhi.botserver.integration.onebot.model.PokeParams;
import com.haruhi.botserver.integration.onebot.model.RequestBox;
import com.haruhi.botserver.integration.onebot.model.SelfInfo;
import com.haruhi.botserver.integration.onebot.model.SendMsgResp;
import com.haruhi.botserver.integration.onebot.model.SyncResponse;
import com.haruhi.botserver.shared.util.IdUtil;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.shared.context.EventContext;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.io.Closeable;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;


/**
 * go-cqhttp文档：https://docs.go-cqhttp.org/api
 * napcat文档：https://napneko.github.io/develop/api
 *
 */
@Slf4j
public class Bot implements Closeable {

    @Setter
    @Getter
    private Long id;//机器人qq号
    private WebSocketSession session;
    @Getter
    private SelfInfo selfInfo;
    // 机器人是否在线（收到下线通知/生命周期disable时为false）
    @Getter
    private volatile boolean online = true;
    // 最近一次心跳是否正常
    @Getter
    private volatile Boolean heartbeatGood;
    // 最近一次心跳时间（秒级时间戳）
    @Getter
    private volatile long lastHeartbeatTime;

    private static final int SEND_TIME_LIMIT_MILLIS = 10 * 1000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 512 * 1024;
    private static final ExecutorService UPLOAD_FILE_VIRTUAL_EXECUTOR = EventContext.wrap(Executors.newVirtualThreadPerTaskExecutor());

    private final ExecutorService uploadFileQueue;

    public Bot(Long id, WebSocketSession session) {
        this.id = id;
        this.uploadFileQueue = EventContext.wrap(Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "bot-upload-file-queue-" + session.getId());
            thread.setDaemon(true);
            return thread;
        }));
        setSession(session);
    }

    public void setSession(WebSocketSession session) {
        if (session instanceof ConcurrentWebSocketSessionDecorator) {
            this.session = session;
            return;
        }
        this.session = new ConcurrentWebSocketSessionDecorator(
                session, SEND_TIME_LIMIT_MILLIS, BUFFER_SIZE_LIMIT_BYTES);
    }

    @Override
    public void close() throws IOException {
        uploadFileQueue.shutdownNow();
        failAllPending(new IOException("bot连接已关闭"));
        session.close();
    }

    public String getSessionId(){
        return session != null ? session.getId() : null;
    }

    /**
     * 会话是否还开着
     * <p>
     * 与 {@link #isOnline()} 不是一回事：QQ 已登录不代表链接还在，
     * 主动发送前需要确认连接没断，否则消息写进已关闭的会话只会抛异常。
     */
    public boolean isSessionOpen(){
        WebSocketSession current = this.session;
        return current != null && current.isOpen();
    }

    public String getBotName(){
        if (selfInfo != null) {
            return StringUtils.isNotBlank(selfInfo.getNickname()) ? selfInfo.getNickname() : SysConstants.DEFAULT_NAME;
        }
        return SysConstants.DEFAULT_NAME;
    }

    public void refreshSelfInfo(){
        SyncResponse<SelfInfo> response = getLoginInfo(10 * 1000);
        if (response.isSuccess() && response.getData() != null) {
            selfInfo = response.getData();
        }
    }

    /**
     * 标记机器人为离线
     */
    public void markOffline() {
        this.online = false;
        failAllPending(new IOException("bot已离线"));
    }

    /**
     * 更新心跳信息
     * @param online 是否在线
     * @param good 心跳是否正常
     * @param lastHeartbeatTime 心跳时间（秒级时间戳）
     */
    public void updateHeartbeat(boolean online, Boolean good, long lastHeartbeatTime) {
        this.online = online;
        this.heartbeatGood = good;
        this.lastHeartbeatTime = lastHeartbeatTime;
    }

    /**
     * 发送群消息
     * @param groupId 群号
     * @param message 消息
     * @param autoEscape 是否以纯文本发送 true:以纯文本发送，不解析cq码 false:解析cq码
     */
    public void sendGroupMessage(Long groupId, String message, boolean autoEscape){
        RequestBox<Params> requestBox = new RequestBox<>();
        requestBox.setAction(QqClientActionEnum.SEND_GROUP_MSG.getAction());

        Params params = new Params();
        params.setMessageType(MessageTypeEnum.group.getType());
        params.setAutoEscape(autoEscape);
        params.setGroupId(groupId);
        params.setMessage(message);

        requestBox.setParams(params);
        sendMessage(JSONObject.toJSONString(requestBox));
    }

    /**
     * 发送消息
     * 根据messageType来发送群还是私聊
     * @param userId 对方qq
     * @param groupId 群号
     * @param messageType private:发送私聊（userId生效）   group:发送群聊（groupId生效）
     * @param message 消息
     * @param autoEscape 是否以纯文本发送 true:以纯文本发送，不解析cq码
     */
    public void sendMessage(Long userId,Long groupId,String messageType, String message, boolean autoEscape){
        RequestBox<Params> paramsRequestBox = new RequestBox<>();
        paramsRequestBox.setAction(QqClientActionEnum.SEND_MSG.getAction());

        Params params = new Params();
        params.setMessageType(messageType);
        params.setAutoEscape(autoEscape);
        params.setUserId(userId);
        params.setGroupId(groupId);
        params.setMessage(message);

        paramsRequestBox.setParams(params);

        sendMessage(JSONObject.toJSONString(paramsRequestBox));
    }


    /**
     * 发送戳一戳
     * @param userId 必填
     * @param groupId 选填 不填时则：私发戳一戳
     */
    public void sendPoke(Long userId, Long groupId){
        RequestBox<PokeParams> pokeRequest = new RequestBox<>();
        pokeRequest.setAction(QqClientActionEnum.SEND_POKE.getAction());

        PokeParams params = new PokeParams();
        params.setUserId(userId);
        params.setTargetId(userId);
        params.setGroupId(groupId);
        pokeRequest.setParams(params);

        sendMessage(JSONObject.toJSONString(pokeRequest));
    }

    /**
     * 发送群消息
     * @param groupId 群号
     * @param message 消息
     */
    public void sendGroupMessage(Long groupId, List<MessageHolder> message){
//        RequestBox<Params<List<MessageHolder>>> requestBox = new RequestBox<>();
//        requestBox.setAction(QqClientActionEnum.SEND_GROUP_MSG.getAction());
//
//        Params<List<MessageHolder>> params = new Params<>();
//        params.setMessageType(MessageTypeEnum.group.getType());
//        params.setGroupId(groupId);
//        params.setMessage(message);
//
//        requestBox.setParams(params);
//        sendMessage(JSONObject.toJSONString(requestBox));

        sendMessage(null, groupId, MessageTypeEnum.group.getType(), message);
    }

    public void sendPrivateMessage(Long userId, List<MessageHolder> message){
        sendMessage(userId, null, MessageTypeEnum.privat.getType(), message);
    }

    public void sendMessage(Long userId, Long groupId, String messageType, List<MessageHolder> message){
        RequestBox<Params<List<MessageHolder>>> paramsRequestBox = new RequestBox<>();
        paramsRequestBox.setAction(QqClientActionEnum.SEND_MSG.getAction());

        Params<List<MessageHolder>> params = new Params<>();
        params.setMessageType(messageType);
        params.setUserId(userId);
        params.setGroupId(groupId);
        params.setMessage(message);

        paramsRequestBox.setParams(params);

        sendMessage(JSONObject.toJSONString(paramsRequestBox));
    }

    public SyncResponse<SendMsgResp> sendSyncMessage(Long userId, Long groupId, String messageType, List<MessageHolder> message, long timeout){
        Params<List<MessageHolder>> params = new Params<>();
        params.setMessageType(messageType);
        params.setUserId(userId);
        params.setGroupId(groupId);
        params.setMessage(message);
        return sendSyncRequest(QqClientActionEnum.SEND_MSG, params, timeout, new TypeReference<SyncResponse<SendMsgResp>>(){});
    }

    /**
     * 发送合并转消息
     * 异步
     * @param userId
     * @param groupId
     * @param messageType
     * @param messages
     */
    public void sendForwardMessage(Long userId,Long groupId,String messageType, List<ForwardMsgItem> messages){
        RequestBox<ForwardMsgParams> forwardRequest = new RequestBox<>();
        forwardRequest.setAction(QqClientActionEnum.SEND_FORWARD_MSG.getAction());

        ForwardMsgParams params = new ForwardMsgParams();
        params.setUserId(userId);
        params.setGroupId(groupId);
        params.setMessageType(messageType);
        params.setMessages(messages);
        forwardRequest.setParams(params);

        sendMessage(JSONObject.toJSONString(forwardRequest));
    }

    /**
     * 发送合并转发消息
     * 同步
     * @param userId
     * @param groupId
     * @param messageType
     * @param messages
     * @param timeout 超时 ms
     * @return
     */
    public SyncResponse<SendMsgResp> sendSyncForwardMessage(Long userId, Long groupId, String messageType,
                                                            List<ForwardMsgItem> messages, long timeout){
        ForwardMsgParams params = new ForwardMsgParams();
        params.setUserId(userId);
        params.setGroupId(groupId);
        params.setMessageType(messageType);
        params.setMessages(messages);
        return sendSyncRequest(QqClientActionEnum.SEND_FORWARD_MSG, params, timeout, new TypeReference<SyncResponse<SendMsgResp>>(){});
    }

    /**
     * 发送合并转消息 增强
     * 异步
     * @param userId
     * @param groupId
     * @param messageType
     * @param messages
     * @param source 消息卡片顶部 和 打开消息框的标题 文案
     * @param news 消息卡片中间文案
     * @param summary 消息卡片底部文案
     * @param prompt 暂未发现用处 napcat文档解释：外显
     */
    public void sendForwardMessageEnhance(Long userId,Long groupId,String messageType, List<ForwardMsgItem> messages,
                                          String source,List<String> news,String summary,String prompt){
        RequestBox<ForwardMsgParams> forwardRequest = new RequestBox<>();
        forwardRequest.setAction(QqClientActionEnum.SEND_FORWARD_MSG.getAction());

        ForwardMsgParams params = new ForwardMsgParams();
        params.setUserId(userId);
        params.setGroupId(groupId);
        params.setMessageType(messageType);
        params.setMessages(messages);

        params.setSource(source);
        if (org.apache.commons.collections4.CollectionUtils.isNotEmpty(news)) {
            params.setNews(
                    news.stream().map(ForwardMsgParams.News::new).collect(Collectors.toList())
            );
        }
        params.setSummary(summary);
        params.setPrompt(prompt);
        forwardRequest.setParams(params);
        sendMessage(JSONObject.toJSONString(forwardRequest));
    }


    public void sendMessage(String text){
        try {
            sendMessageOrThrow(text);
        } catch (IllegalStateException ignored) {
            // 异步发送失败 已在sendMessageOrThrow中记录日志
        }
    }

    private void sendMessageOrThrow(String text){
        try {
            log.debug("发送消息给gocq {}",text);
            session.sendMessage(new TextMessage(text));
        } catch (Exception e) {
            DbLog.error(BusinessModuleEnum.BOT_WS,
                    "发送消息发生异常,session:{},消息：{}",session,text,e);
            throw new IllegalStateException("发送websocket消息失败", e);
        }
    }

    /**
     * 同步请求等待者 echo -> future
     */
    private final Map<String, CompletableFuture<JSONObject>> pendingRequests = new ConcurrentHashMap<>();

    public void putEchoResult(String echo, JSONObject val){
        log.debug("echo message {}\n{}",echo,val);
        CompletableFuture<JSONObject> future = pendingRequests.remove(echo);
        if (future != null) {
            future.complete(val);
            return;
        }
        // 超时或断连后晚到的响应 直接丢弃 避免残留内存
        log.warn("无等待者的echo响应,已丢弃,echo:{}",echo);
    }

    /**
     * 给好友点赞
     * @param userId
     * @param times
     * @param timeout
     * @return
     */
    public SyncResponse<String> sendLike(Long userId,int times,long timeout){
        Map<String, Object> map = new HashMap<>(2);
        map.put("user_id",userId);
        map.put("times",times);
        return sendSyncRequest(QqClientActionEnum.SEND_LIKE, map, timeout,new TypeReference<SyncResponse<String>>() {});
    }

    /**
     * 获取消息详情对象
     * @param messageId
     * @param timeout
     * @return
     */
    public SyncResponse<Message> getMsg(String messageId, long timeout){
        Map<String, Object> map = new HashMap<>(1);
        map.put("message_id",Long.parseLong(messageId));
        return sendSyncRequest(QqClientActionEnum.GET_MSG, map, timeout,new TypeReference<SyncResponse<Message>>() {});
    }


    public SyncResponse<SelfInfo> getLoginInfo(long timeout){
        return sendSyncRequest(QqClientActionEnum.GET_LOGIN_INGO, null, timeout, new TypeReference<SyncResponse<SelfInfo>>() {});
    }


    /**
     * 获取好友列表
     * @param noCache
     * @param timeout
     * @return
     */
    public SyncResponse<List<FriendInfo>> getFriendList(boolean noCache,long timeout){
        Map<String, Object> params = new HashMap<>(1);
        params.put("no_cache",noCache);
        return sendSyncRequest(QqClientActionEnum.GET_FRIEND_LIST, params, timeout, new TypeReference<SyncResponse<List<FriendInfo>>>() {
        });
    }

    /**
     * 获取群成员
     * @param groupId 群号
     * @return
     */
    public SyncResponse<List<GroupMember>> getGroupMemberList(Long groupId, long timeout){
        Map<String, Object> params = new HashMap<>(1);
        params.put("group_id",groupId);
        return sendSyncRequest(QqClientActionEnum.GET_GROUP_MEMBER_LIST, params, timeout, new TypeReference<SyncResponse<List<GroupMember>>>() {
        });
    }

    /**
     * 获取群成员信息
     * @param groupId 群号
     * @param userId 群成员qq号
     * @return
     */
    public SyncResponse<GroupMember> getGroupMemberInfo(Long groupId, Long userId, long timeout){
        Map<String, Object> params = new HashMap<>(3);
        params.put("group_id",groupId);
        params.put("user_id",userId);
        return sendSyncRequest(QqClientActionEnum.GET_GROUP_MEMBER_INFO, params, timeout, new TypeReference<SyncResponse<GroupMember>>() {
        });
    }

    public SyncResponse<List<GroupInfo>> getGroupList(boolean noCache,long timeout){
        Map<String, Object> params = new HashMap<>(1);
        params.put("no_cache",noCache);
        return sendSyncRequest(QqClientActionEnum.GET_GROUP_LIST, params, timeout, new TypeReference<SyncResponse<List<GroupInfo>>>() {
        });
    }
    public SyncResponse<GroupInfo> getGroupInfo(Long groupId, boolean noCache,long timeout){
        Map<String, Object> params = new HashMap<>(2);
        params.put("group_id",groupId);
        params.put("no_cache",noCache);
        return sendSyncRequest(QqClientActionEnum.GET_GROUP_INFO, params, timeout, new TypeReference<SyncResponse<GroupInfo>>() {
        });
    }


    public SyncResponse<GroupAtAllRemainInfo> getGroupAtAllRemain(Long groupId, long timeout){
        return sendSyncRequest(QqClientActionEnum.GET_GROUP_AT_ALL_REMAIN, Map.of("group_id",groupId), timeout, new TypeReference<SyncResponse<GroupAtAllRemainInfo>>() {});
    }


    /**
     * 发送私聊文件
     * @param userId
     * @param filePath 该文件必须与gocqhttp在同一主机上
     * @param fileName
     * @param timeout
     * @return
     */
    public SyncResponse<String> uploadPrivateFile(Long userId, String filePath, String fileName, long timeout){
        return executeUploadFile(() -> doUploadPrivateFile(userId, filePath, fileName, timeout));
    }

    public void uploadPrivateFile(Long userId, String filePath, String fileName, long timeout,
                                  Consumer<SyncResponse<String>> callback){
        executeUploadFileAsync(() -> doUploadPrivateFile(userId, filePath, fileName, timeout), callback);
    }

    private SyncResponse<String> doUploadPrivateFile(Long userId, String filePath, String fileName, long timeout) {
        Map<String, Object> param = new HashMap<>(3);
        param.put("user_id",userId);
        param.put("file",filePath);
        param.put("name",fileName);
        return sendSyncRequest(QqClientActionEnum.UPLOAD_PRIVATE_FILE, param, timeout, new TypeReference<SyncResponse<String>>() {});
    }

    /**
     * 上传群文件
     * @param groupId
     * @param filePath 文件绝对路径
     * @param fileName
     * @param folderId 父级目录id
     * @param timeout
     * @return
     */
    public SyncResponse<String> uploadGroupFile(Long groupId, String filePath, String fileName,String folderId, long timeout){
        return executeUploadFile(() -> doUploadGroupFile(groupId, filePath, fileName, folderId, timeout));
    }

    public void uploadGroupFile(Long groupId, String filePath, String fileName,String folderId, long timeout,
                                Consumer<SyncResponse<String>> callback){
        executeUploadFileAsync(() -> doUploadGroupFile(groupId, filePath, fileName, folderId, timeout), callback);
    }

    private SyncResponse<String> doUploadGroupFile(Long groupId, String filePath, String fileName,String folderId, long timeout) {
        Map<String, Object> param = new HashMap<>(3);
        param.put("group_id",groupId);
        param.put("file",filePath);
        param.put("name",fileName);
        param.put("folder",folderId);
        return sendSyncRequest(QqClientActionEnum.UPLOAD_GROUP_FILE, param, timeout, new TypeReference<SyncResponse<String>>() {});
    }

    private SyncResponse<String> executeUploadFile(Supplier<SyncResponse<String>> uploadTask) {
        if (isUploadFileParallel()) {
            return uploadTask.get();
        }

        try {
            return uploadFileQueue.submit(uploadTask::get).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("排队上传文件线程中断", e);
        } catch (ExecutionException e) {
            log.error("排队上传文件执行异常", e);
        } catch (RejectedExecutionException e) {
            log.error("排队上传文件任务提交失败", e);
        }
        return SyncResponse.failed();
    }

    private void executeUploadFileAsync(Supplier<SyncResponse<String>> uploadTask,
                                        Consumer<SyncResponse<String>> callback) {
        Executor executor = isUploadFileParallel() ? UPLOAD_FILE_VIRTUAL_EXECUTOR : uploadFileQueue;
        try {
            CompletableFuture
                    .supplyAsync(uploadTask, executor)
                    .whenComplete((response, throwable) -> handleUploadFileCallback(callback, response, throwable));
        } catch (RejectedExecutionException e) {
            log.error("异步上传文件任务提交失败", e);
            handleUploadFileCallback(callback, SyncResponse.failed(), null);
        }
    }

    private void handleUploadFileCallback(Consumer<SyncResponse<String>> callback,
                                          SyncResponse<String> response,
                                          Throwable throwable) {
        SyncResponse<String> callbackResponse = response;
        if (throwable != null) {
            log.error("异步上传文件执行异常", throwable);
            callbackResponse = SyncResponse.failed();
        }
        if (callback != null) {
            try {
                callback.accept(callbackResponse);
            } catch (Exception e) {
                log.error("异步上传文件callback执行异常", e);
            }
        }
    }

    private boolean isUploadFileParallel() {
        return Configs.getBool(ConfigKey.BOT_UPLOAD_FILE_PARALLEL);
    }

    /**
     * 用gocq去下载文件
     * @param url
     * @param threadCount
     * @param httpHeaders
     * @param timeout
     * @return 返回gocq下载到的文件绝对路径
     */
    public SyncResponse<DownloadFileResp> downloadFile(String url, int threadCount, HttpHeaders httpHeaders, long timeout){

        Map<String, Object> param = new HashMap<>(3);
        param.put("url",url);
        param.put("thread_count",threadCount);

        if(httpHeaders != null && !httpHeaders.isEmpty()){
            List<String> headStrs = new ArrayList<>();
            for (Map.Entry<String, String> entry :  httpHeaders.toSingleValueMap().entrySet()) {
                StringBuilder item = new StringBuilder(entry.getKey() + "=");
                for (String s : Arrays.asList(entry.getValue())) {
                    item.append(s).append(";");
                }
                headStrs.add(item.toString());
            }
            param.put("headers",JSONObject.toJSONString(headStrs));

        }
        return sendSyncRequest(QqClientActionEnum.DOWNLOAD_FILE, param, timeout, new TypeReference<SyncResponse<DownloadFileResp>>() { });
    }


    /***
     * 发送同步消息
     * @param action 终结点
     * @param params 参数
     * @param timeout 超时 ms
     * @param <T>
     * @return
     */
    public <T,R> SyncResponse<R> sendSyncRequest(QqClientActionEnum action, T params, long timeout, TypeReference<SyncResponse<R>> typeReference){
        RequestBox<T> requestBox = new RequestBox<>();
        requestBox.setParams(params);
        requestBox.setAction(action.getAction());
        String echo = IdUtil.uuid();
        requestBox.setEcho(echo);

        try {
            return sendSyncRequest(JSONObject.toJSONString(requestBox), echo, timeout, typeReference);
        }catch (InterruptedException e){
            log.error("发送同步消息线程中断异常,echo:{}",echo,e);
        } catch (ExecutionException e) {
            log.error("发送同步消息执行异常,echo:{}",echo,e);
        } catch (TimeoutException e) {
            log.error("发送同步消息超时,echo:{}",echo,e);
        } catch (Exception e) {
            log.error("发送同步消息异常,echo:{}",echo,e);
        }
        return SyncResponse.failed();
    }

    public <R> SyncResponse<R> sendSyncRequest(String text,String echo, long timeout, TypeReference<SyncResponse<R>> typeReference)
            throws ExecutionException, InterruptedException, TimeoutException {
        CompletableFuture<JSONObject> future = new CompletableFuture<>();
        // 先注册再发送 避免响应先于注册到达而丢失 同时检测echo冲突
        if (pendingRequests.putIfAbsent(echo, future) != null) {
            throw new IllegalStateException("echo重复,已存在未完成的同echo请求,echo:" + echo);
        }
        try {
            sendMessageOrThrow(text);

            log.debug("echo: {}",echo);
            JSONObject res = future.get(timeout, TimeUnit.MILLISECONDS);
            SyncResponse<R> resJavaObject = res.toJavaObject(typeReference);
            resJavaObject.setRaw(res);
            log.debug("echo: {},result: {}",echo,res);
            return resJavaObject;
        }finally {
            pendingRequests.remove(echo, future);
        }
    }

    /**
     * 立即失败所有等待中的同步请求 避免断连后仍等到超时
     */
    private void failAllPending(Throwable cause) {
        for (String echo : pendingRequests.keySet()) {
            CompletableFuture<JSONObject> future = pendingRequests.remove(echo);
            if (future != null) {
                future.completeExceptionally(cause);
            }
        }
    }
}
