package com.haruhi.botserver.features.chatrecord.service;

import com.haruhi.botserver.features.contacts.service.GroupInfoSqliteService;
import com.haruhi.botserver.administration.service.SqliteDatabaseService;

import com.haruhi.botserver.configuration.service.Configs;

import com.haruhi.botserver.configuration.metadata.ConfigKey;

import cn.hutool.core.text.StrFormatter;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.alibaba.excel.write.metadata.WriteSheet;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.haruhi.botserver.bootstrap.WebResourceConfig;
import com.haruhi.botserver.infrastructure.logging.DbLog;
import com.haruhi.botserver.integration.onebot.model.CqCodeTypeEnum;
import com.haruhi.botserver.infrastructure.persistence.DataBaseConst;
import com.haruhi.botserver.integration.onebot.model.MessageTypeEnum;
import com.haruhi.botserver.shared.constant.BusinessModuleEnum;
import com.haruhi.botserver.shared.model.BaseResp;
import com.haruhi.botserver.integration.onebot.model.ForwardMsgItem;
import com.haruhi.botserver.integration.onebot.model.Message;
import com.haruhi.botserver.integration.onebot.model.MessageHolder;
import com.haruhi.botserver.integration.onebot.model.Sender;
import com.haruhi.botserver.features.chatrecord.persistence.entity.ChatRecordExtendSqlite;
import com.haruhi.botserver.features.chatrecord.persistence.entity.ChatRecordExtendV2;
import com.haruhi.botserver.features.chatrecord.persistence.entity.ChatRecordGroup;
import com.haruhi.botserver.features.chatrecord.persistence.entity.ChatRecordPrivate;
import com.haruhi.botserver.features.chatrecord.persistence.entity.ChatRecordSqlite;
import com.haruhi.botserver.features.contacts.persistence.entity.GroupInfoSqlite;
import com.haruhi.botserver.features.chatrecord.model.ChatRecordVo;
import com.haruhi.botserver.shared.error.BusinessException;
import com.haruhi.botserver.features.chatrecord.handler.FindGroupChatHandler;
import com.haruhi.botserver.features.contacts.handler.GroupWordCloudHandler;
import com.haruhi.botserver.features.chatrecord.persistence.mapper.ChatRecordExtendSqliteMapper;
import com.haruhi.botserver.features.chatrecord.persistence.mapper.ChatRecordExtendV2Mapper;
import com.haruhi.botserver.features.chatrecord.persistence.mapper.ChatRecordGroupMapper;
import com.haruhi.botserver.features.chatrecord.persistence.mapper.ChatRecordPrivateMapper;
import com.haruhi.botserver.features.chatrecord.persistence.mapper.ChatRecordSqliteMapper;
import com.haruhi.botserver.infrastructure.wordcloud.WordCloudScene;
import com.haruhi.botserver.infrastructure.wordcloud.WordSlicesTask;
import com.haruhi.botserver.shared.util.CollectionUtil;
import com.haruhi.botserver.shared.util.CqCodeUtil;
import com.haruhi.botserver.shared.util.ImageUtil;
import com.haruhi.botserver.shared.util.DateTimeUtil;
import com.haruhi.botserver.shared.util.FileUtil;
import com.haruhi.botserver.shared.util.TextCompressionUtils;
import com.haruhi.botserver.infrastructure.wordcloud.WordCloudUtil;
import com.haruhi.botserver.features.chatrecord.support.ChatRecordExportBody;
import com.haruhi.botserver.features.chatrecord.model.ChatRecordQueryReq;
import com.haruhi.botserver.shared.model.CodeNameReq;
import com.haruhi.botserver.features.chatrecord.model.GroupChatUserResp;
import com.haruhi.botserver.bot.session.Bot;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.util.Strings;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.MessageFormat;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class ChatRecordService{
    @Autowired
    private ChatRecordGroupMapper chatRecordGroupMapper;
    @Autowired
    private ChatRecordPrivateMapper chatRecordPrivateMapper;
    @Autowired
    private SqliteDatabaseService sqliteDatabaseService;
    @Autowired
    private ChatRecordExtendV2Mapper chatRecordExtendV2Mapper;
    @Autowired
    private WebResourceConfig abstractPathConfig;


    @Autowired
    private ChatRecordSqliteMapper chatRecordSqliteMapper;
    @Autowired
    private ChatRecordExtendSqliteMapper chatRecordExtendSqliteMapper;
    @Autowired
    private GroupInfoSqliteService groupInfoSqliteService;

    public List<ChatRecordVo> groupMsgContext(long groupId, long id, long offset1, long offset2) {
        long start = id + offset1;
        long end = id + offset2;
        if (Math.abs(end - start) > 501) {
            throw new BusinessException("对话上下文范围过大");
        }
        String chatTableName = sqliteDatabaseService.getChatTableName(groupId, null);
        List<ChatRecordGroup> chatRecordGroups = chatRecordGroupMapper.selectListByIdBetween(chatTableName, start, end);
        if (chatRecordGroups.isEmpty()) {
            return Collections.emptyList();
        }
        chatRecordGroups.sort(Comparator.comparing(ChatRecordGroup::getTime));
        PageInfo<ChatRecordGroup> pageInfo = new PageInfo<>();
        pageInfo.setList(chatRecordGroups);
        PageInfo<ChatRecordVo> pageInfoRes = this.groupChat2Vo(pageInfo, groupId);
        return pageInfoRes.getList();
    }

    /**
     * 供 AI group_history 工具使用：按 id 倒序取最近 N 条，再还原成时间正序。
     */
    public List<ChatRecordGroup> recentGroupMessages(Long groupId, int limit) {
        String tableName = sqliteDatabaseService.getChatTableName(groupId, null);
        if (!sqliteDatabaseService.checkTableExists(tableName)) {
            return Collections.emptyList();
        }
        int safeLimit = Math.max(1, Math.min(limit, 50));
        List<ChatRecordGroup> list = chatRecordGroupMapper.selectRecent(tableName, safeLimit);
        list.sort(Comparator.comparing(ChatRecordGroup::getId));
        return list;
    }

    /**
     * 查询某个群、某个 bot 在指定时间范围内的全部聊天记录（按时间正序）。
     * <p>
     * 供群聊总结使用：过滤已删除记录与机器人自身消息；表不存在时返回空列表。
     * 时间格式为 {@code yyyy-MM-dd HH:mm:ss}，与聊天记录表的 time 字段一致。
     */
    public List<ChatRecordGroup> groupMessagesBetween(Long groupId, Long selfId, String startTime, String endTime) {
        if (groupId == null || selfId == null) {
            return Collections.emptyList();
        }
        String tableName = sqliteDatabaseService.getChatTableName(groupId, null);
        if (!sqliteDatabaseService.checkTableExists(tableName)) {
            return Collections.emptyList();
        }
        ChatRecordQueryReq req = new ChatRecordQueryReq();
        req.setGroupId(groupId);
        req.setSelfId(selfId);
        req.setStartTime(startTime);
        req.setEndTime(endTime);
        req.setSort("asc");
        List<ChatRecordGroup> list = chatRecordGroupMapper.selectList(tableName, req);
        if (CollectionUtils.isEmpty(list)) {
            return Collections.emptyList();
        }
        return list.stream()
                .filter(Objects::nonNull)
                .filter(r -> r.getDeleted() == null || r.getDeleted() == 0)
                .filter(r -> r.getUserId() != null && !r.getUserId().equals(selfId))
                .sorted(Comparator.comparing((ChatRecordGroup r) -> StringUtils.defaultString(r.getTime()))
                        .thenComparing(r -> r.getId() == null ? 0L : r.getId()))
                .collect(Collectors.toList());
    }


    public List<ChatRecordVo> groupMsgContextByTime(long groupId, long id, long offset1, long offset2) {
        offset1 = Math.abs(offset1);
        offset2 = Math.abs(offset2);
        if (offset1 + offset2 > 500) {
            throw new BusinessException("对话上下文范围过大");
        }
        String tableName = sqliteDatabaseService.getChatTableName(groupId, null);

        ChatRecordGroup keyMsg = chatRecordGroupMapper.selectById(tableName, id);

        List<ChatRecordGroup> beforeMsg = chatRecordGroupMapper.selectListByTime(tableName, true, keyMsg.getTime(), offset1);
        beforeMsg.removeIf(v -> Objects.equals(v.getId(), id));
        beforeMsg.sort(Comparator.comparing(ChatRecordGroup::getTime));

        beforeMsg.add(keyMsg);

        List<ChatRecordGroup> afterMsg = chatRecordGroupMapper.selectListByTime(tableName, false, keyMsg.getTime(), offset2);
        afterMsg.removeIf(v -> Objects.equals(v.getId(), id));

        beforeMsg.addAll(afterMsg);

        if (beforeMsg.isEmpty()) {
            return Collections.emptyList();
        }
        PageInfo<ChatRecordGroup> pageInfo = new PageInfo<>();
        pageInfo.setList(beforeMsg);
        PageInfo<ChatRecordVo> pageInfoRes = this.groupChat2Vo(pageInfo, groupId);
        return pageInfoRes.getList();
    }


    public List<ChatRecordVo> privateMsgContext(long selfId, long targetId, long id, long offset1, long offset2) {
        offset1 = Math.abs(offset1);
        offset2 = Math.abs(offset2);
        if (offset1 + offset2 > 500) {
            throw new BusinessException("对话上下文范围过大");
        }

        String chatTableName = sqliteDatabaseService.getChatTableName(null, selfId);
        ChatRecordPrivate chatRecordPrivate = chatRecordPrivateMapper.selectById(chatTableName, id);

        List<ChatRecordPrivate> beforeMsg = chatRecordPrivateMapper.selectListByTime(chatTableName, targetId,true, chatRecordPrivate.getTime(), offset1);
        beforeMsg.removeIf(v -> Objects.equals(v.getId(), id));
        beforeMsg.sort(Comparator.comparing(ChatRecordPrivate::getTime));

        List<ChatRecordPrivate> afterMsg = chatRecordPrivateMapper.selectListByTime(chatTableName, targetId,false, chatRecordPrivate.getTime(), offset2);
        afterMsg.removeIf(v -> Objects.equals(v.getId(), id));

        beforeMsg.add(chatRecordPrivate);
        beforeMsg.addAll(afterMsg);


        PageInfo<ChatRecordPrivate> pageInfo = new PageInfo<>();
        pageInfo.setList(beforeMsg);
        PageInfo<ChatRecordVo> pageInfoRes = this.privateChat2Vo(pageInfo, selfId);
        return pageInfoRes.getList();

    }


    public ChatRecordExtendV2 selectChatRecordExtendOne(ChatRecordQueryReq request) {
        Long chatRecordId = request.getChatId();
        Long userId = request.getUserId();
        Long groupId = request.getGroupId();
        Long selfId = request.getSelfId();
        String messageType = request.getMessageType();
        MessageTypeEnum messageTypeEnum = MessageTypeEnum.getEnumByType(messageType);

        LambdaQueryWrapper<ChatRecordExtendV2> wrapper = new LambdaQueryWrapper<ChatRecordExtendV2>()
                .eq(ChatRecordExtendV2::getChatRecordId, chatRecordId)
                .eq(ChatRecordExtendV2::getUserId, userId)
                .last("limit 1");
        switch (messageTypeEnum) {
            case MessageTypeEnum.group -> wrapper.eq(ChatRecordExtendV2::getGroupId, groupId);
            case MessageTypeEnum.privat -> wrapper.eq(ChatRecordExtendV2::getSelfId, selfId)
                    .isNull(ChatRecordExtendV2::getGroupId);
            case null, default -> {}
        }
        ChatRecordExtendV2 extendV2 = chatRecordExtendV2Mapper.selectOne(wrapper);
        if (extendV2 == null) {
            List<ChatRecordExtendV2> chatRecordExtendV2s = chatRecordExtendV2Mapper.selectList(new LambdaQueryWrapper<ChatRecordExtendV2>()
                    .eq(ChatRecordExtendV2::getChatRecordId, chatRecordId)
                    .eq(ChatRecordExtendV2::getUserId, userId));
            if (!chatRecordExtendV2s.isEmpty()) {
                if (chatRecordExtendV2s.size() == 1) {
                    return chatRecordExtendV2s.getFirst();
                }
                extendV2 = chatRecordExtendV2s.stream()
                        .filter(ce -> {
                            if (messageTypeEnum == null) {
                                return false;
                            }
                            return switch (messageTypeEnum) {
                                case MessageTypeEnum.group -> Objects.equals(ce.getGroupId(), groupId);
                                case MessageTypeEnum.privat -> ce.getGroupId() == null && Objects.equals(ce.getSelfId(), selfId);
                            };
                        }).findFirst()
                        .orElse(null);
            }
        }
        if (extendV2 == null) {
            return null;
        }
        byte[] rawWsMessageBinary = extendV2.getRawWsMessageBinary();
        if (Objects.nonNull(rawWsMessageBinary) && rawWsMessageBinary.length > 0) {
            try {
                extendV2.setRawWsMessage(TextCompressionUtils.decompress(rawWsMessageBinary));
                extendV2.setRawWsMessageBinary(null);
            } catch (IOException e) {
                log.error("raw消息解压失败",e);
            }
        }
        return extendV2;
    }


    public void saveChatRecord(Message record) {
        Long userId = record.getUserId();
        if (record.isGroupMsg()) {
            Long groupId = record.getGroupId();
            String tableName = DataBaseConst.T_CHAT_RECORD_GROUP_PREFIX + groupId;
            ChatRecordGroup chatRecordGroup = new ChatRecordGroup();
            Sender sender = record.getSender();
            if (sender != null) {
                chatRecordGroup.setCard(sender.getCard());
                chatRecordGroup.setNickname(sender.getNickname());
            }
            chatRecordGroup.setMessageId(record.getMessageId());
            chatRecordGroup.setUserId(userId);
            chatRecordGroup.setContent(record.getRawMessage());
            chatRecordGroup.setSelfId(record.getSelfId());
            chatRecordGroup.setTime(this.getTime(record.getTime()));
            sqliteDatabaseService.createChatRecordGroupIfNotExists(groupId);
            chatRecordGroupMapper.insert(tableName, chatRecordGroup);
            this.saveExtendV2(chatRecordGroup.getId(), record);
            return;
        }

        String tableName = DataBaseConst.T_CHAT_RECORD_PRIVATE_PREFIX + record.getSelfId();
        ChatRecordPrivate chatRecordPrivate = new ChatRecordPrivate();
        Sender sender = record.getSender();
        if (sender != null) {
            chatRecordPrivate.setNickname(sender.getNickname());
        }
        chatRecordPrivate.setMessageId(record.getMessageId());
        chatRecordPrivate.setUserId(userId);
        chatRecordPrivate.setTargetId(record.getTargetId());
        chatRecordPrivate.setContent(record.getRawMessage());
        chatRecordPrivate.setTime(this.getTime(record.getTime()));
        sqliteDatabaseService.createChatRecordPrivateIfNotExists(record.getSelfId());
        chatRecordPrivateMapper.insert(tableName, chatRecordPrivate);
        this.saveExtendV2(chatRecordPrivate.getId(), record);
    }

    private void saveExtendV2(Long chatId, Message record) {
        ChatRecordExtendV2 recordExtendV2 = new ChatRecordExtendV2();
        recordExtendV2.setChatRecordId(chatId);
        recordExtendV2.setUserId(record.getUserId());
        recordExtendV2.setSelfId(record.getSelfId());
        recordExtendV2.setMessageType(record.getMessageType());
        if (record.isGroupMsg()) {
            recordExtendV2.setGroupId(record.getGroupId());
        }
        boolean aBoolean = Configs.getBool(ConfigKey.CHAT_RECORD_RAW_COMPRESS, true);
        if (aBoolean) {
            try {
                recordExtendV2.setRawWsMessageBinary(TextCompressionUtils.compress(record.getRawMsg()));
            } catch (IOException e) {
                recordExtendV2.setRawWsMessage(record.getRawMsg());
                log.error(StrFormatter.format("压缩raw异常：{}",e.getMessage()), e);
            }
        }else{
            recordExtendV2.setRawWsMessage(record.getRawMsg());
        }
        chatRecordExtendV2Mapper.insert(recordExtendV2);
    }



    private String getTime(Long time){
        if (time == null) {
            return DateTimeUtil.dateTimeFormat(new Date(), DateTimeUtil.PatternEnum.yyyyMMddHHmmss);
        }
        if(String.valueOf(time).length() == 10){
            return DateTimeUtil.dateTimeFormat(new Date(time * 1000), DateTimeUtil.PatternEnum.yyyyMMddHHmmss);
        }else{
            return DateTimeUtil.dateTimeFormat(time, DateTimeUtil.PatternEnum.yyyyMMddHHmmss);
        }
    }

    public PageInfo groupChat2Vo(PageInfo pageInfo, Long groupId){
        List<ChatRecordGroup> records = pageInfo.getList();
        if (CollectionUtils.isEmpty(records)) {
            return pageInfo;
        }

        Map<Long, List<GroupInfoSqlite>> groupMap = groupInfoSqliteService.selectMapByGroupIds(Collections.singletonList(groupId));

        List<ChatRecordVo> list = records.stream().map(r -> {
            ChatRecordVo e = new ChatRecordVo();
            BeanUtils.copyProperties(r, e);

            e.setUserAvatarUrl(ImageUtil.getAvatarUrl(e.getUserId(), false));
            e.setSelfAvatarUrl(ImageUtil.getAvatarUrl(e.getSelfId(), false));
            e.setGroupAvatarUrl(ImageUtil.getGroupAvatarUrl(groupId, false));
            e.setGroupId(groupId);
            e.setMessageType(MessageTypeEnum.group.getType());
            List<GroupInfoSqlite> groupInfo = groupMap.get(groupId);
            if (groupInfo != null) {
                e.setGroupName(groupInfo.getFirst().getGroupName());
            }
            return e;
        }).toList();
        pageInfo.setList(list);
        return pageInfo;
    }

    public PageInfo privateChat2Vo(PageInfo pageInfo, Long selfId){
        List<ChatRecordPrivate> records = pageInfo.getList();
        if (CollectionUtils.isEmpty(records)) {
            return pageInfo;
        }

        List<ChatRecordVo> list = records.stream().map(r -> {
            ChatRecordVo e = new ChatRecordVo();
            BeanUtils.copyProperties(r, e);

            e.setSelfId(selfId);
            e.setUserAvatarUrl(ImageUtil.getAvatarUrl(e.getUserId(), false));
            e.setSelfAvatarUrl(ImageUtil.getAvatarUrl(selfId, false));
            e.setMessageType(MessageTypeEnum.privat.getType());
            if(!Objects.equals(selfId, e.getUserId())){
                e.setTargetId(e.getUserId());
            }
            if (Objects.nonNull(e.getTargetId())) {
                e.setTargetAvatarUrl(ImageUtil.getAvatarUrl(e.getTargetId(), false));
            }
            return e;
        }).toList();
        pageInfo.setList(list);
        return pageInfo;
    }

    public PageInfo search(ChatRecordQueryReq request, boolean page, boolean needCount) {

        if (CollectionUtils.isNotEmpty(request.getDatetimerange())) {
            request.setStartTime(request.getDatetimerange().getFirst());
            if (request.getDatetimerange().size() > 1) {
                request.setEndTime(request.getDatetimerange().getLast());
            }
        }
        if (MessageTypeEnum.group.getType().equals(request.getMessageType())) {
            String chatTableName = sqliteDatabaseService.getChatTableName(request.getGroupId(), null);
            boolean b = sqliteDatabaseService.checkTableExists(chatTableName);
            if (!b){
                throw new BusinessException("Table不存在："+chatTableName);
            }

            return this.groupChat2Vo(this.groupSearch(request, chatTableName, page, needCount), request.getGroupId());
        }
        if (MessageTypeEnum.privat.getType().equals(request.getMessageType())) {
            String chatTableName = sqliteDatabaseService.getChatTableName(null, request.getSelfId());
            boolean b = sqliteDatabaseService.checkTableExists(chatTableName);
            if (!b){
                throw new BusinessException("Table不存在："+chatTableName);
            }
            return this.privateChat2Vo(this.privateSearch(request, chatTableName, page, needCount), request.getSelfId());
        }
        throw new BusinessException("查询消息错误：request.getMessageType() = "+request.getMessageType());
    }

    public PageInfo<GroupChatUserResp> queryUser(CodeNameReq req) {
        String tableName = sqliteDatabaseService.getChatTableName(req.getGroupId(), null);
        if (tableName == null) {
            return PageInfo.emptyPageInfo();
        }
        String prop = this.getProp(req.getProp());
        String order = this.getOrder(req.getOrder());
        PageInfo<GroupChatUserResp> pageInfo;
        if (req.getNeedPage()) {
            pageInfo = PageHelper.startPage(req.getCurrentPage(), req.getPageSize())
                    .doSelectPageInfo(() -> {
                        chatRecordGroupMapper.selectUserInGroup(tableName, prop, order);
                    });
        }else{
            List<GroupChatUserResp> list = chatRecordGroupMapper.selectUserInGroup(tableName, prop, order);
            pageInfo = new PageInfo<>();
            pageInfo.setList(list);
            pageInfo.setSize(list.size());
            pageInfo.setTotal(list.size());
        }
        List<GroupChatUserResp> list = pageInfo.getList();
        List<Long> ids = list.stream().map(GroupChatUserResp::getId).toList();
        Map<Long, List<ChatRecordGroup>> map = new HashMap<>();
        if (CollectionUtils.isNotEmpty(ids)) {
            List<ChatRecordGroup> chatRecordGroups = chatRecordGroupMapper.selectByIds(tableName, ids);
            map = chatRecordGroups.stream().collect(Collectors.groupingBy(ChatRecordGroup::getId));
        }
        Map<Long, List<ChatRecordGroup>> finalMap = map;
        list.forEach(e->{
            List<ChatRecordGroup> chatRecordGroups = finalMap.get(e.getId());
            if (CollectionUtils.isNotEmpty(chatRecordGroups)) {
                ChatRecordGroup chatRecordGroup = chatRecordGroups.getFirst();
                e.setCard(chatRecordGroup.getCard());
                e.setNickname(chatRecordGroup.getNickname());
            }
            e.setUserAvatarUrl(ImageUtil.getAvatarUrl(e.getUserId(), false));
        });
        return pageInfo;
    }
    private String getProp(String orderParam){
        String defProp = "count";
        List<String> props = Arrays.asList("time",defProp);
        return props.contains(orderParam) ? orderParam : defProp;
    }
    private String getOrder(String orderParam) {
        String order = "desc";
        if (StringUtils.isNotBlank(orderParam)) {
            if ("ascending".equalsIgnoreCase(orderParam)) {
                order = "asc";
            }
            if ("descending".equalsIgnoreCase(orderParam)) {
                order = "desc";
            }
        }
        return order;
    }

    public PageInfo groupSearch(ChatRecordQueryReq request, String tableName, boolean page, boolean needCount) {
        if (page) {
            return PageHelper.startPage(request.getCurrentPage(),request.getPageSize(), needCount).<ChatRecordGroup>doSelectPageInfo(() -> {
                chatRecordGroupMapper.selectList(tableName, request);
            });
        }
        List<ChatRecordGroup> chatRecordGroups = chatRecordGroupMapper.selectList(tableName, request);
        return new PageInfo<>(chatRecordGroups);
    }

    public PageInfo privateSearch(ChatRecordQueryReq request, String tableName, boolean page, boolean needCount) {
        if (page) {
            return PageHelper.startPage(request.getCurrentPage(),request.getPageSize(), needCount).doSelectPageInfo(() -> {
                chatRecordPrivateMapper.selectList(tableName, request);
            });
        }
        List<ChatRecordPrivate> chatRecordPrivates = chatRecordPrivateMapper.selectList(tableName, request);
        return new PageInfo<>(chatRecordPrivates);
    }


    /**
     * 导出群聊天记录
     * @param groupId
     * @param qqs
     * @return
     */
    public BaseResp<File> exportGroupChatRecord(Long groupId, List<String> qqs) {
        long l = System.currentTimeMillis();
        ChatRecordQueryReq param = new ChatRecordQueryReq();
        param.setMessageType(MessageTypeEnum.group.getType());
        param.setGroupId(groupId);
        param.setUserIds(CollectionUtils.isNotEmpty(qqs) ? qqs.stream()
                .filter(StringUtils::isNotBlank)
                .distinct()
                .map(Long::parseLong)
                .toList() : null);
        PageInfo<ChatRecordVo> pageInfo = this.search(param, false, false);
        long l4 = System.currentTimeMillis() - l;
        List<ChatRecordVo> list = pageInfo.getList();
        log.info("查询聊天记录完成，耗时：{} 数量：{}",l4, list.size());
        if(CollectionUtils.isEmpty(list)){
            return BaseResp.fail("未查到聊天记录");
        }

        long l1 = System.currentTimeMillis();
        WriteSheet sheet1 = EasyExcel.writerSheet(1, "群聊记录")
                .head(ChatRecordExportBody.class)
                .build();
        String fileName = "group_chat_record_" + groupId+"_"+ System.currentTimeMillis() + ".xlsx";
        FileUtil.mkdirs(FileUtil.getExcelDir());
        File file = new File(FileUtil.getExcelDir() + File.separator + fileName);
        if (file.exists()) {
            file.delete();
        }
        ExcelWriter excelWriter = null;
        OutputStream outputStream = null;
        try {
            outputStream = Files.newOutputStream(file.toPath());
            excelWriter = EasyExcel.write(outputStream).build();
            excelWriter.write(convertObjToExcelData(list),sheet1);
            excelWriter.finish();
            long l2 = System.currentTimeMillis() - l;
            long l3 = System.currentTimeMillis() - l1;
            log.info("生成Excel耗时：{} 总耗时：{}",l3,l2);
            return BaseResp.success(file);
        }catch (Exception e){
            log.error("生成群聊记录excel异常",e);
            return BaseResp.fail(e.getMessage());
        }finally {
            if (outputStream != null) {
                try {
                    outputStream.close();
                } catch (IOException e) { }
            }
            if (excelWriter != null) {
                try {
                    excelWriter.finish();
                }catch (Exception e){  }
            }
        }
    }

    private List<ChatRecordExportBody> convertObjToExcelData(List<ChatRecordVo> chatRecordList){
        return chatRecordList.stream().map(record -> {
            ChatRecordExportBody exportBody = new ChatRecordExportBody();
            exportBody.setCard(record.getCard());
            exportBody.setNickName(record.getNickname());
            exportBody.setUserId(String.valueOf(record.getUserId()));
            exportBody.setContent(record.getContent());
            exportBody.setCreateTime(record.getTime());
            return exportBody;
        }).toList();
    }


    public void sendGroupChatList(Bot bot, Message message, FindGroupChatHandler.Param param) {
        String startTime = DateTimeUtil.dateTimeFormat(limitDate(param), DateTimeUtil.PatternEnum.yyyyMMddHHmmss);

        ChatRecordQueryReq req = new ChatRecordQueryReq();
        req.setMessageType(MessageTypeEnum.group.getType());
        req.setGroupId(message.getGroupId());
        req.setSelfId(message.getSelfId());
        req.setStartTime(startTime);
        req.setSort("asc");

        List<String> userIds = CqCodeUtil.getCqParams(message.getRawMessage(), CqCodeTypeEnum.at, "qq");
        if(!CollectionUtils.isEmpty(userIds)){
            req.setUserIds(userIds.stream().map(Long::parseLong).toList());
        }
//        if(FindGroupChatHandler.MessageType.IMAGE.equals(param.getMessageType())){
//            // 仅查询图片类型
//            queryWrapper.like(ChatRecordSqlite::getContent,"[CQ:image").like(ChatRecordSqlite::getContent,"subType=0");
//        }else if(FindGroupChatHandler.MessageType.TXT.equals(param.getMessageType())){
//            queryWrapper.notLike(ChatRecordSqlite::getContent,"[CQ:");
//        }
        // 升序
        PageInfo<ChatRecordVo> pageInfo = this.search(req, false, false);
        List<ChatRecordVo> chatList = pageInfo.getList();
        if(CollectionUtils.isEmpty(chatList)){
            bot.sendGroupMessage(message.getGroupId(), MessageHolder.instanceText("该条件下没有聊天记录。"));
            return;
        }
        int limit = 80;
        if(chatList.size() > limit){
            // 记录条数多于80张,分开发送
            List<List<ChatRecordVo>> lists = CollectionUtil.averageAssignList(chatList, limit);
            lists.forEach(list -> {
                partSend(bot,list,message);
            });
        }else{
            partSend(bot,chatList,message);
        }
    }
    private void partSend(Bot bot, List<ChatRecordVo> chatList, Message message){
        List<ForwardMsgItem> forwardMsgItems = new ArrayList<>(chatList.size());
        for (ChatRecordVo e : chatList) {
            ForwardMsgItem instance = ForwardMsgItem.instance(e.getUserId(), getName(e), MessageHolder.instanceText(e.getContent()));
            forwardMsgItems.add(instance);
        }
        bot.sendForwardMessage(message.getUserId(),message.getGroupId(),message.getMessageType(),forwardMsgItems);

    }
    private String getName(ChatRecordVo e){
        try {
            if(Strings.isNotBlank(e.getCard().trim())){
                return e.getCard();
            }
            if(Strings.isNotBlank(e.getNickname().trim())){
                return e.getNickname();
            }
        }catch (Exception ex){
        }
        return "noname";
    }
    private Date limitDate(FindGroupChatHandler.Param param){
        Date res = null;
        Date current = new Date();
        switch (param.getUnit()){
            case DAY:
                if (param.getNum() > 15) {
                    param.setNum(15);
                }
                res = DateTimeUtil.addDay(current,-(param.getNum()));
                break;
            case HOUR:
                int limit = 15 * 24;
                if (param.getNum() > limit) {
                    param.setNum(limit);
                }
                res = DateTimeUtil.addHour(current,-(param.getNum()));
                break;
            default:
                break;
        }
        return res;
    }


    public void sendWordCloudImage(Bot bot, GroupWordCloudHandler.RegexEnum regexEnum, boolean groupMode,
                                   Long targetUserId, String dateKey, Message message) {
        // 解析查询条件
        log.info("开始处理群词云图：{}，群模式：{}，目标用户：{}", regexEnum.getRegex(), groupMode, targetUserId);
        // 仅群年度词云、群本月词云每天最多生成一次，其他类型每次重新生成
        boolean dailyCache = groupMode
                && (regexEnum == GroupWordCloudHandler.RegexEnum.YEAR || regexEnum == GroupWordCloudHandler.RegexEnum.MONTH);
        String targetKey = groupMode ? "group" : "u" + targetUserId;
        // 非每日缓存每次都生成新文件，避免后一次触发覆盖前一次还没发送完的图片
        String fileName = regexEnum.getUnit() + "-" + message.getSelfId() + "-" + message.getGroupId() + "-" + targetKey
                + (dailyCache ? "-" + dateKey : "-" + UUID.randomUUID()) + ".png";
        File wordCloudDir = FileUtil.mkdirs(FileUtil.getWordCloudDir());
        File outPutFile = new File(wordCloudDir, fileName);

        // 当天已生成过，直接发送已有图片
        if (dailyCache && outPutFile.exists() && outPutFile.length() > 0) {
            log.info("群词云图已存在，直接发送：{}", outPutFile.getAbsolutePath());
            sendWordCloudImageFile(bot, message.getGroupId(), outPutFile);
            return;
        }

        String date = DateTimeUtil.dateTimeFormat(limitDate(regexEnum), DateTimeUtil.PatternEnum.yyyyMMddHHmmss);
        // 从数据库查询聊天记录：群模式查全群，个人模式只查目标用户
        String chatTableName = sqliteDatabaseService.getChatTableName(message.getGroupId(), null);
        List<Long> longs = groupMode ? null : Collections.singletonList(targetUserId);
        List<String> list = Arrays.stream(GroupWordCloudHandler.RegexEnum.values()).map(GroupWordCloudHandler.RegexEnum::getRegex).toList();

        List<ChatRecordGroup> corpus = chatRecordGroupMapper.selectWordCloudCorpus(chatTableName, message.getSelfId(), longs,date ,list);
        if (CollectionUtils.isEmpty(corpus)) {
            bot.sendGroupMessage(message.getGroupId(),MessageHolder.instanceText("没有聊天记录"));
            return;
        }

        try{
            // 开始分词
            long l = System.currentTimeMillis();
            List<String> collect = corpus.stream().map(ChatRecordGroup::getContent).collect(Collectors.toList());
            List<String> strings = WordSlicesTask.execute(collect, WordCloudScene.GROUP);
            // 设置权重（无效词过滤已在分词策略内部完成）
            Map<String, Integer> map = WordCloudUtil.setFrequency(strings);
            if(strings == null || org.springframework.util.CollectionUtils.isEmpty(map)){
                bot.sendGroupMessage(message.getGroupId(),
                        MessageHolder.instanceText("分词为0，本次不生成词云图"));
                return;
            }
            long l1 = System.currentTimeMillis();
            // 提示语体现词云范围：群模式为整个群，个人模式为发送者或@指定用户
            String wordCloudTarget = "整个群";
            if (!groupMode) {
                String name = resolveWordCloudTargetName(message, targetUserId, corpus);
                wordCloudTarget = MessageFormat.format("【{0}】({1})", name, String.valueOf(targetUserId));
            }
            bot.sendGroupMessage(message.getGroupId(),
                    MessageHolder.instanceText(MessageFormat.format("开始生成{0}的词云图...\n聊天记录：{1}条\n分成{2}个词，耗时{3}毫秒",
                            wordCloudTarget, String.valueOf(corpus.size()), String.valueOf(strings.size()), String.valueOf(l1 - l))));
            // 开始生成图片
            // 词云中心头像：群模式用群头像，个人模式用目标用户头像
            String avatarUrl = groupMode
                    ? ImageUtil.getGroupAvatarUrl(message.getGroupId(), true)
                    : ImageUtil.getAvatarUrl(targetUserId, true);
            File tempFile = new File(wordCloudDir, fileName + "." + UUID.randomUUID() + ".tmp.png");
            try {
                // 词云图生成方案切换：v1 与 v2 二选一，注释当前方案、放开另一方案即可
                // v1：随机起点 + 并发落位
//                WordCloudUtil.generateWordCloudImageV1(map, tempFile.getAbsolutePath());
                // v2：权重越大越靠近中心 + 正中心头像
                WordCloudUtil.generateWordCloudImageV2(map, tempFile.getAbsolutePath(), avatarUrl);
                moveWordCloudFile(tempFile, outPutFile);
            } finally {
                FileUtil.deleteFile(tempFile);
            }
            if (!outPutFile.exists() || outPutFile.length() == 0) {
                throw new IllegalStateException("词云图片未生成：" + outPutFile.getAbsolutePath());
            }
            log.info("生成词云图完成,耗时:{}",System.currentTimeMillis() - l1);
            // 生成图片完成,发送图片
            sendWordCloudImageFile(bot, message.getGroupId(), outPutFile);
        }catch (Exception e){
            bot.sendGroupMessage(message.getGroupId(),
                    MessageHolder.instanceText(MessageFormat.format("生成词云图片异常：{0}",e.getMessage())));
            DbLog.error(BusinessModuleEnum.WORD_CLOUD,"生成词云图片异常",e);
        }
    }

    private String resolveWordCloudTargetName(Message message, Long targetUserId, List<ChatRecordGroup> corpus) {
        if (Objects.equals(targetUserId, message.getUserId()) && message.getSender() != null) {
            Sender sender = message.getSender();
            if (StringUtils.isNotBlank(sender.getCard())) {
                return sender.getCard();
            }
            if (StringUtils.isNotBlank(sender.getNickname())) {
                return sender.getNickname();
            }
        }
        ChatRecordGroup first = corpus.getFirst();
        if (StringUtils.isNotBlank(first.getCard())) {
            return first.getCard();
        }
        if (StringUtils.isNotBlank(first.getNickname())) {
            return first.getNickname();
        }
        return String.valueOf(targetUserId);
    }

    private void moveWordCloudFile(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void sendWordCloudImageFile(Bot bot, Long groupId, File imageFile) {
        String url = Configs.getBool(ConfigKey.SAME_MACHINE_QQCLIENT)
                ? "file://" + imageFile.getAbsolutePath()
                : abstractPathConfig.webWordCloudPath() + "/" + imageFile.getName() + "?t=" + imageFile.lastModified();
        log.info("群词云图片地址：{}", url);
        bot.sendGroupMessage(groupId, Collections.singletonList(MessageHolder.instanceImage(url)));
    }

    private Date limitDate(GroupWordCloudHandler.RegexEnum regexEnum){
        Date res = null;
        Date current = new Date();
        switch (regexEnum.getUnit()){
            case YEAR:
                res = DateTimeUtil.formatToDate(current, DateTimeUtil.PatternEnum.yyyy);
                break;
            case MONTH:
                res = DateTimeUtil.formatToDate(current, DateTimeUtil.PatternEnum.yyyyMM);
                break;
            case WEEK:
                // 获取本周第一天日期
                Calendar calendar = Calendar.getInstance();
                calendar.setTime(current);
                calendar.set(Calendar.DAY_OF_WEEK, 2);
                calendar.set(Calendar.HOUR_OF_DAY, 0);
                calendar.set(Calendar.MINUTE, 0);
                calendar.set(Calendar.SECOND, 0);
                calendar.set(Calendar.MILLISECOND, 0);
                res = calendar.getTime();
                break;
            case DAY:
                res = DateTimeUtil.formatToDate(current, DateTimeUtil.PatternEnum.yyyyMMdd);
                break;
            default:
                break;
        }
        return res;
    }
    public void migratePrivateData(Long selfId){
        int pageSize = 1000;
        int currentPage = 1;
        LambdaQueryWrapper<ChatRecordSqlite> eq = new LambdaQueryWrapper<ChatRecordSqlite>()
                .eq(ChatRecordSqlite::getMessageType, MessageTypeEnum.privat.getType())
                .eq(ChatRecordSqlite::getSelfId, selfId);
        while (true){
            PageInfo<ChatRecordSqlite> pageinfo = PageHelper.startPage(currentPage, pageSize, false).doSelectPageInfo(() -> {
                chatRecordSqliteMapper.selectList(eq);
            });
            if (CollectionUtils.isEmpty(pageinfo.getList())) {
                log.info("执行完成：{}",selfId);
                break;
            }

            List<ChatRecordSqlite> records = pageinfo.getList();
            List<MutablePair<ChatRecordPrivate, Long>> list = records.stream().map(e -> {
                ChatRecordPrivate chatRecordPrivate = new ChatRecordPrivate();
                chatRecordPrivate.setTime(e.getTime());
                chatRecordPrivate.setContent(e.getContent());
                chatRecordPrivate.setUserId(e.getUserId());
                chatRecordPrivate.setNickname(e.getNickname());
                chatRecordPrivate.setDeleted(e.getDeleted());
                chatRecordPrivate.setMessageId(e.getMessageId());
                return MutablePair.of(chatRecordPrivate, e.getId());
            }).toList();
            List<Long> list1 = records.stream().map(ChatRecordSqlite::getId).toList();
            List<ChatRecordExtendSqlite> chatRecordExtendSqlites = chatRecordExtendSqliteMapper.selectList(new LambdaQueryWrapper<ChatRecordExtendSqlite>()
                    .in(ChatRecordExtendSqlite::getChatRecordId, list1));

            for (MutablePair<ChatRecordPrivate, Long> mutablePair : list) {
                Long oldId = mutablePair.getRight();
                ChatRecordPrivate left = mutablePair.getLeft();

                String chatTableName = sqliteDatabaseService.getChatTableName(null, selfId);
                sqliteDatabaseService.createChatRecordPrivateIfNotExists(selfId);
                chatRecordPrivateMapper.insert(chatTableName, left);

                chatRecordExtendSqlites.stream().filter(ex -> oldId.equals(ex.getChatRecordId())).findFirst().ifPresent(ex -> {
                    ChatRecordExtendV2 recordExtendV2 = new ChatRecordExtendV2();
                    recordExtendV2.setChatRecordId(left.getId());
                    recordExtendV2.setUserId(left.getUserId());
                    recordExtendV2.setRawWsMessage(ex.getRawWsMessage());
                    chatRecordExtendV2Mapper.insert(recordExtendV2);
                });
            }
            currentPage++;
        }
    }

    public void migrateGroupData(Long groupId){
        int pageSize = 1000;
        int currentPage = 1;
        while (true){
            LambdaQueryWrapper<ChatRecordSqlite> eq = new LambdaQueryWrapper<ChatRecordSqlite>()
                    .eq(ChatRecordSqlite::getGroupId, groupId);
            PageInfo<ChatRecordSqlite> pageinfo = PageHelper.startPage(currentPage, pageSize, false).doSelectPageInfo(() -> {
                chatRecordSqliteMapper.selectList(eq);
            });

            if (CollectionUtils.isEmpty(pageinfo.getList())) {
                log.info("执行完成：{}",groupId);
                break;
            }

            List<ChatRecordSqlite> records = pageinfo.getList();
            List<MutablePair<ChatRecordGroup, Long>> list = records.stream().map(e -> {
                ChatRecordGroup chatRecordGroup = new ChatRecordGroup();
                chatRecordGroup.setTime(e.getTime());
                chatRecordGroup.setContent(e.getContent());
                chatRecordGroup.setUserId(e.getUserId());
                chatRecordGroup.setSelfId(e.getSelfId());
                chatRecordGroup.setCard(e.getCard());
                chatRecordGroup.setNickname(e.getNickname());
                chatRecordGroup.setDeleted(e.getDeleted());
                chatRecordGroup.setMessageId(e.getMessageId());
                return MutablePair.of(chatRecordGroup, e.getId());
            }).toList();
            List<Long> list1 = records.stream().map(ChatRecordSqlite::getId).toList();
            List<ChatRecordExtendSqlite> chatRecordExtendSqlites = chatRecordExtendSqliteMapper.selectList(new LambdaQueryWrapper<ChatRecordExtendSqlite>()
                    .in(ChatRecordExtendSqlite::getChatRecordId, list1));

            for (MutablePair<ChatRecordGroup, Long> mutablePair : list) {
                Long oldId = mutablePair.getRight();
                ChatRecordGroup left = mutablePair.getLeft();

                String chatTableName = sqliteDatabaseService.getChatTableName(groupId, null);
                sqliteDatabaseService.createChatRecordGroupIfNotExists(groupId);
                chatRecordGroupMapper.insert(chatTableName, left);

                chatRecordExtendSqlites.stream().filter(ex -> oldId.equals(ex.getChatRecordId())).findFirst().ifPresent(ex -> {
                    ChatRecordExtendV2 recordExtendV2 = new ChatRecordExtendV2();
                    recordExtendV2.setChatRecordId(left.getId());
                    recordExtendV2.setUserId(left.getUserId());
                    recordExtendV2.setGroupId(groupId);
                    recordExtendV2.setRawWsMessage(ex.getRawWsMessage());
                    chatRecordExtendV2Mapper.insert(recordExtendV2);
                });
            }

            currentPage++;
        }
    }



}
