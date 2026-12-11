package com.haruhi.botserver.features.reply.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.haruhi.botserver.features.reply.model.AtBotModeEnum;
import com.haruhi.botserver.infrastructure.persistence.DataBaseConst;
import com.haruhi.botserver.integration.onebot.model.MessageTypeEnum;
import com.haruhi.botserver.shared.util.FileUtil;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.util.Arrays;

@Data
@TableName(value = DataBaseConst.T_CUSTOM_REPLY)
public class CustomReplySqlite {


    @TableId(value = "id",type = IdType.AUTO)
    private Long id;
    private String regex;
    private String reply;
    /**
     * 状态开关：0 启用 / 1 禁用，默认 0（启用）
     * <p>
     * 字段名是历史遗留（原来表示"已删除"），实际作用已改成启用开关：
     * 1 只是不参与 bot 匹配（不进内存缓存），数据仍然留在管理端列表里，随时可以改回 0 重新启用。
     * 真正不要了的记录走 deleteBatch 从库里删掉。
     */
    private Integer deleted;

    /**
     * 消息类型，取值等价于 {@link com.haruhi.botserver.integration.onebot.model.MessageHolderTypeEnum}
     * 目前自定义回复只支持 text/image/video/record，text 时取 reply 字段发送
     */
    private String cqType;
    private String relativePath;// 优先 相对路径 父级目录为：程序目录/replyCustom
    private String url;//文件url
    private String groupIds;// 为空：群聊情况下 所有群可触发
    private String messageType;// 为空：群聊私聊都可触发

    /**
     * 触发时对 @机器人 的要求，取值见 {@link AtBotModeEnum}，默认 required
     * <p>
     * 私聊没有 at 概念，三种状态都按纯文本处理
     */
    private String atBotMode;

    /**
     * 同一个 regex 下的数据条数（即"随机回复组"的大小），仅管理端列表展示用，不落库
     */
    @TableField(exist = false)
    private Integer groupCount;

    private static final String FILE_URI_PREFIX = "file:///";

    /**
     * 非法/空值按默认的 required 处理
     */
    public AtBotModeEnum atBotMode(){
        return AtBotModeEnum.getByCode(atBotMode);
    }

    public String getAbsolutePath(){
        if(StringUtils.isBlank(relativePath)){
            return null;
        }
        return relativePath.startsWith(File.separator) ? FileUtil.getCustomReplyDir() + relativePath
                : FileUtil.getCustomReplyDir() + File.separator + relativePath;
    }

    /**
     * 非文本消息发送时使用的文件地址：优先本地相对路径，其次 url
     * @return 都为空时返回 null
     */
    public String getFile(){
        String absolutePath = getAbsolutePath();
        return StringUtils.isNotBlank(absolutePath) ? FILE_URI_PREFIX + absolutePath : url;
    }


    public boolean pass(String msgType, String groupId){
        if(StringUtils.isBlank(msgType)){
            return false;
        }
        if (StringUtils.isNotBlank(messageType) && !messageType.equals(msgType)) {
            return false;
        }
        return pass(msgType, this.groupIds, groupId);
    }

    private boolean pass(String msgType, String groupIds, String groupId){
        if (MessageTypeEnum.privat.getType().equals(msgType)) {
            return true;
        }
        if (MessageTypeEnum.group.getType().equals(msgType)) {
            if(StringUtils.isBlank(groupIds)){
                return true;
            }
            return Arrays.asList(groupIds.split(",")).contains(groupId);
        }
        return false;
    }
}
