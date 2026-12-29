package com.haruhi.botserver.configuration.metadata;

import com.haruhi.botserver.configuration.service.Configs;
import com.haruhi.botserver.features.jmcomic.util.JmLineCatalog;

import lombok.Getter;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全部配置项声明
 * <p>
 * 这里是配置的<b>唯一声明处</b>：key、所属文件、类型、默认值、是否可热更新、前端分组等。
 * 实际取值通过 {@link Configs} 读取，读写文件通过 {@link com.haruhi.botserver.configuration.service.ConfigHub}。
 * <p>
 * 约定：
 * <ul>
 *     <li>key 使用 properties 风格的点分命名，同时作为 Spring 的属性名，因此 {@code application.yml} 中同名配置会被 {@code ./config/*.properties} 覆盖</li>
 *     <li>{@code hot=true} 表示修改后通过 {@link Configs} 立刻生效，无需重启；直接读 Configs 的代码天然支持</li>
 *     <li>{@code hot=false} 表示该值在应用启动阶段就已确定（端口、数据源、条件装配等），修改后必须重启</li>
 * </ul>
 */
@Getter
public enum ConfigKey {

    // ============================ WebUI ============================
    WEBUI_LOGIN_USERNAME(ConfigFile.WEBUI, "login.username", ConfigType.STRING, "haruhi", false,
            "WebUI登录账号", 10, "WebUI登录账号"),
    WEBUI_LOGIN_PASSWORD(ConfigFile.WEBUI, "login.password", ConfigType.SECRET, "123123", false,
            "WebUI登录密码，同时也是druid监控台账号密码", 20, "WebUI登录密码"),
    WEBUI_SESSION_MAX(ConfigFile.WEBUI, "login.session.max", ConfigType.INT, "6", false,
            "内存中token最大数量", 30, "登录会话上限"),
    WEBUI_LOGIN_EXPIRE(ConfigFile.WEBUI, "login.expire", ConfigType.INT, "30", false,
            "内存token过期时长，单位分钟", 40, "登录过期时长(分钟)"),
    WEBUI_JWT_EXPIRE(ConfigFile.WEBUI, "login.jwt.expire", ConfigType.INT, "24", false,
            "JWT有效时长，单位小时", 50, "JWT有效时长(小时)"),
    WEBUI_JWT_SECRET(ConfigFile.WEBUI, "login.jwt.secret", ConfigType.SECRET,
            "QBgu5c4xfA4_6Ky8A_QnO_XW238-YD7Y6EH7HQKAyM8OiCNbn6xCcN-5BaZGysxA", false,
            "JWT签名密钥，留空会导致启动失败", 60, "JWT签名密钥"),
    WEBUI_JWT_GRACE(ConfigFile.WEBUI, "login.jwt.grace", ConfigType.INT, "30", false,
            "JWT宽限时长，目前无用", 70, "JWT宽限时长"),
    WEBUI_DRUID_ENABLED(ConfigFile.WEBUI, "druid.enabled", ConfigType.BOOL, "false", false,
            "是否开启druid监控台，需重启", 80, "Druid监控台开关"),
    WEBUI_DRUID_MONITOR_URL_ENABLED(ConfigFile.WEBUI, "druid.monitor.url.enabled", ConfigType.BOOL, "false", false,
            "是否开启druid的URL监控，需重启", 90, "Druid URL监控开关"),
    WEBUI_DRUID_MONITOR_URL_SESSION_ENABLED(ConfigFile.WEBUI, "druid.monitor.url.session.enabled", ConfigType.BOOL, "false", false,
            "druid的URL监控是否统计session，需重启", 100, "Druid URL监控统计session"),
    WEBUI_DRUID_MONITOR_SPRING_ENABLED(ConfigFile.WEBUI, "druid.monitor.spring.enabled", ConfigType.BOOL, "false", false,
            "是否开启druid的Spring监控，需重启", 110, "Druid Spring监控开关"),

    // ============================ 应用主配置（application.yml） ============================
    SERVER_PORT(ConfigFile.APPLICATION, "server.port", ConfigType.INT, "8090", false,
            "http服务端口，可在配置管理页修改，修改后需重启", 10, "http服务端口"),
    LOGGING_LEVEL(ConfigFile.APPLICATION, "logging.level.com.haruhi.botserver", ConfigType.STRING, "info", false,
            "本项目自身的日志级别（TRACE/DEBUG/INFO/WARN/ERROR），修改后需重启", 20,
            ControlMeta.select("TRACE,DEBUG,INFO,WARN,ERROR"), "日志级别"),
    INTERNET_HOST(ConfigFile.APPLICATION, "internet-host", ConfigType.STRING, "", true,
            "本服务对外访问的ip或域名，留空自动探测；用于拼接图片url", 30, "对外ip或域名"),
    SAME_MACHINE_QQCLIENT(ConfigFile.APPLICATION, "same-machine-qqclient", ConfigType.BOOL, "true", true,
            "qq客户端是否与本服务在同一台机器，true时图片/语音使用file://本地路径发送", 40, "qq客户端同机部署"),
    PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD_MODE(ConfigFile.APPLICATION, "playwright.skip-browser-download-mode", ConfigType.INT, "0", true,
            "浏览器下载模式 0自动判断（正常优先，失败降级为跳过下载）1强制跳过下载直接使用系统浏览器 2强制使用playwright下载的浏览器；改完下次截图生效", 50,
            ControlMeta.radio("0:自动判断,1:强制跳过下载（用系统浏览器）,2:使用playwright下载的浏览器"), "浏览器下载模式"),


    // ============================ 定时任务 ============================
    JOB_DOWNLOAD_PIXIV_ENABLE(ConfigFile.JOB, "job.downloadPixiv.enable", ConfigType.BOOL, "false", true,
            "是否开启pixiv下载任务", 10, "Pixiv下载任务开关"),
    JOB_DOWNLOAD_PIXIV_CRON(ConfigFile.JOB, "job.downloadPixiv.cron", ConfigType.STRING, "0/15 * 0-7 * * ? *", true,
            "pixiv下载任务cron表达式", 20, "Pixiv下载任务cron表达式"),
    JOB_BILIBILI_LIVE_ENABLE(ConfigFile.JOB, "job.bilibiliLive.enable", ConfigType.BOOL, "false", true,
            "是否开启b站直播推送任务", 30, "B站直播推送任务开关"),
    JOB_BILIBILI_LIVE_CRON(ConfigFile.JOB, "job.bilibiliLive.cron", ConfigType.STRING, "0/30 * * * * ?", true,
            "b站直播状态检测cron表达式", 40, "B站直播推送任务cron表达式"),

    // ============================ 机器人 ============================
    BOT_SUPERUSERS(ConfigFile.BOT, "bot.superusers", ConfigType.LIST, "1527188922", true,
            "机器人超级管理员qq号，多个用逗号分割", 30, "超级管理员"),
    BOT_ACCESS_GROUP(ConfigFile.BOT, "bot.access_groups", ConfigType.LIST, "", true,
            "可使用机器人的群号，多个用逗号分开，留空表示所有群都可使用", 40, ControlMeta.groupSelect(true), "可访问群"),
    BOT_UPLOAD_FILE_PARALLEL(ConfigFile.BOT, "bot.upload_file.parallel", ConfigType.BOOL, "true", true,
            "上传私聊/群文件时是否并发发送请求，false为排队发送", 50, "上传文件并发发送"),
    BOT_SWITCH_DISABLE_GROUP(ConfigFile.BOT, "bot.switch.disable_group", ConfigType.BOOL, "false", true,
            "是否禁用所有群功能（仍保留聊天记录），true为禁用", 60, "禁用所有群功能"),
    BOT_SWITCH_QINGYUNKE_CHAT(ConfigFile.BOT, "bot.switch.qingyunke_chat", ConfigType.BOOL, "true", true,
            "是否启用青云可聊天api，任何命令都未触发时会调用", 70, "青云客聊天"),
    BOT_SWITCH_SEARCH_IMAGE_ALLOW_GROUP(ConfigFile.BOT, "bot.switch.search_image_allow_group", ConfigType.BOOL, "true", true,
            "是否允许群聊中使用识图功能", 80, "群聊识图"),
    BOT_SWITCH_SEARCH_BT_ALLOW_GROUP(ConfigFile.BOT, "bot.switch.search_bt_allow_group", ConfigType.BOOL, "false", true,
            "是否允许群聊中使用bt搜索功能", 90, "群聊bt搜索"),
    BOT_SWITCH_GROUP_INCREASE(ConfigFile.BOT, "bot.switch.group_increase", ConfigType.BOOL, "true", true,
            "是否开启加群提示", 100, "加群提示"),
    BOT_SWITCH_GROUP_DECREASE(ConfigFile.BOT, "bot.switch.group_decrease", ConfigType.BOOL, "true", true,
            "是否开启群成员离群提示", 110, "离群提示"),

    // ============================ WebSocket ============================
    WS_ACCESS_TOKEN(ConfigFile.WEBSOCKET, "bot.ws.access_token", ConfigType.SECRET, "", true,
            "机器人Websocket服务建立连接时的认证token，留空表示无需认证", 10, "连接认证token"),
    WS_MAX_CONNECTIONS(ConfigFile.WEBSOCKET, "bot.ws.max_connections", ConfigType.INT, "5", true,
            "机器人Websocket服务最大连接数，小于0无限制，0表示禁止连接（改成0不会断开已有连接）", 20, "最大连接数"),

    // ============================ 消息推送 ============================
    WECOM_CORP_ID(ConfigFile.NOTIFY, "wecom.corp-id", ConfigType.STRING, "", true,
            "企业ID，企业微信管理后台-我的企业-企业信息-最底部，形如 wwxxxxxxxx", 10, "企业ID"),
    WECOM_AGENT_ID(ConfigFile.NOTIFY, "wecom.agent-id", ConfigType.STRING, "", true,
            "自建应用的AgentId，纯数字，企业微信管理后台-应用管理-自建-应用详情页顶部", 20, "应用AgentId"),
    WECOM_SECRET(ConfigFile.NOTIFY, "wecom.secret", ConfigType.SECRET, "", true,
            "自建应用的Secret，用于换取access_token，泄露等于别人能以该应用身份发消息", 30, "应用Secret"),
    WECOM_CALLBACK_ENABLED(ConfigFile.NOTIFY, "wecom.callback.enabled", ConfigType.BOOL, "false", true,
            "是否启用接收消息回调端点。企业未认证时，需先配置公网IP形式的回调URL通过验证，才能配置企业可信IP", 40,
            "启用接收消息回调"),
    WECOM_CALLBACK_TOKEN(ConfigFile.NOTIFY, "wecom.callback.token", ConfigType.SECRET, "", true,
            "接收消息回调的Token，自定义任意字符串，需与企业微信后台-应用-接收消息中填写的Token一致", 50,
            "回调Token"),
    WECOM_CALLBACK_AES_KEY(ConfigFile.NOTIFY, "wecom.callback.aes-key", ConfigType.SECRET, "", true,
            "接收消息回调的EncodingAESKey，43位，需与企业微信后台-应用-接收消息中填写的值一致", 60,
            "回调EncodingAESKey"),
    WECOM_PUSH_ENABLED(ConfigFile.NOTIFY, "wecom.push.enabled", ConfigType.BOOL, "false", true,
            "是否启用企业微信应用消息推送（消息通知使用），需先配置企业ID、AgentId、Secret并配好企业可信IP", 70,
            "启用应用消息推送"),
    WECOM_PUSH_TO(ConfigFile.NOTIFY, "wecom.push.to", ConfigType.STRING, "@all", true,
            "应用消息接收人，填通讯录中的账号(UserID)，多人用|分隔；@all表示应用可见范围内所有人", 80,
            "消息接收人"),
    WECOM_PUSH_MSGTYPE(ConfigFile.NOTIFY, "wecom.push.msgtype", ConfigType.STRING, "text", true,
            "应用消息类型：text 或 markdown。微信插件（普通微信）不支持 markdown，会显示「暂不支持此消息类型」，"
                    + "需要普通微信接收时必须用 text", 90, "消息类型"),
    NOTIFY_ENABLED(ConfigFile.NOTIFY, "notify.enabled", ConfigType.BOOL, "true", true,
            "消息推送总开关。关闭后任何消息都不再发出，日志仍会记录", 100, "推送开关"),
    NOTIFY_CHANNELS(ConfigFile.NOTIFY, "notify.channels", ConfigType.LIST, "wecom", true,
            "推送渠道，可多选，多个渠道会同时发送，任一成功即视为已送达", 110,
            ControlMeta.selectMultiple("wecom:企业微信应用,webhook:Webhook（群机器人/Bark等）"), "推送渠道"),
    NOTIFY_WEBHOOK_URL(ConfigFile.NOTIFY, "notify.webhook.url", ConfigType.SECRET, "", true,
            "webhook渠道地址，填群机器人地址或Bark地址；地址里带密钥，注意不要外泄", 120, "Webhook地址"),
    NOTIFY_WEBHOOK_TYPE(ConfigFile.NOTIFY, "notify.webhook.type", ConfigType.STRING, "wecom", true,
            "webhook类型，决定请求体格式：企业微信群机器人/钉钉群机器人/飞书群机器人/Bark/通用JSON", 130,
            ControlMeta.select("wecom:企业微信群机器人,dingtalk:钉钉群机器人,feishu:飞书群机器人,bark:Bark,generic:通用JSON"),
            "Webhook类型"),

    // ============================ 识图 ============================
    SEARCH_IMG_SAUCENAO_BASEURL(ConfigFile.SEARCH_IMG, "searchimg.saucenao.baseurl", ConfigType.STRING,
            "https://saucenao.com/search.php", true,
            "saucenao识图接口地址", 10, "SauceNao识图接口地址"),
    SEARCH_IMG_SAUCENAO_APIKEY(ConfigFile.SEARCH_IMG, "searchimg.saucenao.apikey", ConfigType.SECRET, "", true,
            "saucenao识图接口认证key，从 https://saucenao.com 获取", 20, "SauceNao识图API KEY"),
    SEARCH_IMG_AVSCAN_GROUP_BLUR_ENABLED(ConfigFile.SEARCH_IMG, "searchimg.avscan.group.blur.enabled", ConfigType.BOOL,
            "true", true,
            "群聊中 avscan 识图结果里的预览图是否开启高斯模糊；开启后会将图片模糊后再发送，私聊不受影响", 30,
            "群聊预览图高斯模糊"),
    SEARCH_IMG_AVSCAN_GROUP_BLUR_SIGMA(ConfigFile.SEARCH_IMG, "searchimg.avscan.group.blur.sigma", ConfigType.STRING,
            "3.5", true,
            "群聊中 avscan 识图预览图高斯模糊强度（标准差，单位像素），越大越模糊；0或小于0表示不模糊；仅在高斯模糊开启时生效", 40,
            "群聊预览图模糊强度"),

    // ============================ 新闻 ============================
    NEWS_UAPIS_URL(ConfigFile.NEWS, "news.uapis.url", ConfigType.STRING,
            "https://uapis.cn/api/v1/daily/news-image", true,
            "uapis新闻图片接口，接口直接返回图片，请求时自动追加时间戳参数", 10, "uapis新闻图片接口"),
    NEWS_60S_URL(ConfigFile.NEWS, "news.60s.url", ConfigType.STRING,
            "https://60s-static.viki.moe/images/{date}.png", true,
            "60秒读懂世界图片接口，{date}会替换为yyyy-MM-dd格式的当天日期", 20, "60秒新闻图片接口"),
    NEWS_ALAPI_URL(ConfigFile.NEWS, "news.alapi.url", ConfigType.STRING,
            "https://v3.alapi.cn/api/zaobao", true,
            "alapi早报接口，format固定json，取响应中的data.image字段", 30, "alapi早报接口"),
    NEWS_ALAPI_TOKEN(ConfigFile.NEWS, "news.alapi.token", ConfigType.SECRET, "", true,
            "alapi早报接口token，申请免费token地址：https://www.alapi.cn/api/67/introduction 100次/天", 40, "alapi早报token"),

    // ============================ B站 ============================
    BILIBILI_COOKIES_RAW(ConfigFile.BILIBILI, "bilibili.cookies.raw", ConfigType.SECRET, "", true,
            "整条b站cookie（浏览器F12 -> Network -> 任意b站接口 -> Request Headers 里的 Cookie 整段复制）。" +
                    "配置后覆盖下面的sessdata登录态来源，风控概率最低；留空则用下面几项自动拼装。" +
                    "其中的bili_ticket会被忽略，统一使用程序自动生成并定期刷新的那一份", 5, "B站cookie(整条)"),
    BILIBILI_COOKIES_SESSDATA(ConfigFile.BILIBILI, "bilibili.cookies.sessdata", ConfigType.SECRET, "", true,
            "b站cookie中的SESSDATA，用于解析b站视频等需要调用b站api的功能（已配置bilibili.cookies.raw时无需配置）", 10,
            "B站cookie SESSDATA"),
    // 保存接口响应 raw
    BILIBILI_COOKIES_TICKET(ConfigFile.BILIBILI, "bilibili.cookies.ticket", ConfigType.STRING, "", true,
            "请求b站接口自动获取，非必要，可减小风控概率", 30, "B站cookie bili_ticket"),
    BILIBILI_COOKIES_BUVID3(ConfigFile.BILIBILI, "bilibili.cookies.buvid3", ConfigType.STRING, "", true,
            "b站设备标识buvid3，程序首次请求b站接口时自动获取并写入，不要手工修改", 31, "B站cookie buvid3"),
    BILIBILI_COOKIES_BUVID4(ConfigFile.BILIBILI, "bilibili.cookies.buvid4", ConfigType.STRING, "", true,
            "b站设备标识buvid4，程序首次请求b站接口时自动获取并写入，不要手工修改", 32, "B站cookie buvid4"),
    BILIBILI_UPLOAD_VIDEO_DURATION_LIMIT(ConfigFile.BILIBILI, "bilibili.upload_video.duration_limit", ConfigType.INT, "600", true,
            "上传b站视频时长限制，单位秒", 40, "B站上传视频时长限制(秒)"),
    BILIBILI_DOWNLOAD_VIDEO_DURATION_LIMIT(ConfigFile.BILIBILI, "bilibili.download_video.duration_limit", ConfigType.INT, "600", true,
            "下载b站视频时长限制，单位秒", 50, "B站下载视频时长限制(秒)"),

    // ============================ AI ============================
    QIANWEN_API_KEY(ConfigFile.AI, "qianwen.api_key", ConfigType.SECRET, "", true,
            "阿里巴巴千问模型api key", 10, "千问 API Key"),
    DEEP_SEEK_API_KEY(ConfigFile.AI, "ds.api.key", ConfigType.SECRET, "", true,
            "DeepSeek api key", 20, "DeepSeek API Key"),
    DEEP_SEEK_API_BASE_URL(ConfigFile.AI, "ds.api.base_url", ConfigType.STRING, "https://api.deepseek.com", true,
            "DeepSeek api baseurl", 30, "接口地址"),
    DEEP_SEEK_API_TIMEOUT(ConfigFile.AI, "ds.api.timeout", ConfigType.INT, "30", true,
            "DeepSeek 请求超时时长，单位秒", 40, "接口超时(秒)"),

    // ============================ DeepSeek 群聊/私聊 ============================
    DS_CHAT_ENABLE(ConfigFile.AI, "ds.chat.enable", ConfigType.BOOL, "false", true,
            "DeepSeek 聊天总开关；关闭时不会接管任何聊天，青云客保持原逻辑", 100, "总开关"),
    DS_CHAT_MODEL(ConfigFile.AI, "ds.chat.model", ConfigType.STRING, "deepseek-flash", true,
            "DeepSeek 聊天模型", 110, ControlMeta.select("deepseek-flash:deepseek-flash（默认，支持视觉）,deepseek-v4-pro:deepseek-v4-pro（更贵，不支持视觉）"), "模型"),
    DS_CHAT_THINKING(ConfigFile.AI, "ds.chat.thinking", ConfigType.STRING, "disabled", true,
            "是否开启思考模式；聊天默认关闭以降低延迟", 120, ControlMeta.select("disabled:关闭（推荐）,enabled:开启"), "思考模式"),
    DS_CHAT_REASONING_EFFORT(ConfigFile.AI, "ds.chat.reasoning_effort", ConfigType.STRING, "high", true,
            "思考强度，仅思考模式开启时生效", 130, ControlMeta.select("low:low,high:high,max:max"), "思考强度"),
    DS_CHAT_TEMPERATURE(ConfigFile.AI, "ds.chat.temperature", ConfigType.STRING, "1.1", true,
            "采样温度，0~2；思考模式下不生效", 140, "温度"),
    DS_CHAT_MAX_TOKENS(ConfigFile.AI, "ds.chat.max_tokens", ConfigType.INT, "1024", true,
            "单次回复最大 token；JSON 被截断时会内部重试更高值", 150, "输出 Token 上限"),
    DS_CHAT_RETRY(ConfigFile.AI, "ds.chat.retry", ConfigType.INT, "2", true,
            "429/5xx/超时的最大重试次数", 160, "重试次数"),
    DS_CHAT_MAX_CONCURRENT(ConfigFile.AI, "ds.chat.max_concurrent", ConfigType.INT, "4", true,
            "全局并发请求上限", 170, "最大并发"),
    DS_CHAT_DAILY_TOKEN_LIMIT(ConfigFile.AI, "ds.chat.daily_token_limit", ConfigType.INT, "0", true,
            "每日 token 上限，0=不限；达到上限后停止 AI", 180, "每日 Token 上限"),
    DS_CHAT_SESSION_EXPIRE_MINUTES(ConfigFile.AI, "ds.chat.session.expire_minutes", ConfigType.INT, "120", true,
            "内存会话空闲过期时间，单位分钟", 190, "会话过期(分钟)"),
    DS_CHAT_HISTORY_MAX_TURNS(ConfigFile.AI, "ds.chat.history.max_turns", ConfigType.INT, "20", true,
            "注入模型的历史轮数上限", 200, "历史轮数上限"),
    DS_CHAT_HISTORY_MAX_INPUT_TOKENS(ConfigFile.AI, "ds.chat.history.max_input_tokens", ConfigType.INT, "12000", true,
            "输入 token 预算，超出后裁剪最旧历史", 210, "输入 Token 预算"),
    DS_CHAT_ROLE(ConfigFile.AI, "ds.chat.role", ConfigType.STRING, "小鲸鱼", true,
            "全局默认角色卡文件名（不含 .md）；留空=无角色", 220, "默认角色"),
    DS_CHAT_ROLE_MAX_CHARS(ConfigFile.AI, "ds.chat.role.max_chars", ConfigType.INT, "6000", true,
            "角色卡注入字符上限", 230, "角色卡字数上限"),

    DS_CHAT_MEMORY_ENABLE(ConfigFile.AI, "ds.chat.memory.enable", ConfigType.BOOL, "true", true,
            "是否启用会话长期记忆", 270, "长期记忆"),
    DS_CHAT_MEMORY_AUTO_SAVE(ConfigFile.AI, "ds.chat.memory.auto_save", ConfigType.BOOL, "true", true,
            "是否自动保存模型输出 memory 字段中的记忆", 271, "自动保存记忆"),
    DS_CHAT_MEMORY_MAX_ENTRIES(ConfigFile.AI, "ds.chat.memory.max_entries", ConfigType.INT, "20", true,
            "每个会话最多保留的记忆条数", 272, "记忆条数上限"),
    DS_CHAT_MEMORY_MAX_VALUE_CHARS(ConfigFile.AI, "ds.chat.memory.max_value_chars", ConfigType.INT, "200", true,
            "单条记忆值的最大字符数", 273, "单条记忆字数"),
    DS_CHAT_MEMORY_INJECT_MAX(ConfigFile.AI, "ds.chat.memory.inject_max", ConfigType.INT, "10", true,
            "每轮最多注入多少条长期记忆", 274, "注入记忆条数"),
    DS_CHAT_DEDUPE_TTL_SECONDS(ConfigFile.AI, "ds.chat.dedupe_ttl_seconds", ConfigType.INT, "300", true,
            "同一 messageId 重复事件的去重窗口，单位秒", 240, "去重窗口(秒)"),
    DS_CHAT_IGNORE_USER_IDS(ConfigFile.AI, "ds.chat.ignore_user_ids", ConfigType.LIST, "", true,
            "不触发 AI 的 QQ 号黑名单，逗号分隔", 250, "忽略 QQ 名单"),
    DS_CHAT_VISION_ENABLE(ConfigFile.AI, "ds.chat.vision.enable", ConfigType.BOOL, "false", true,
            "是否把图片传给 deepseek-flash 做视觉理解；关闭时只发 [图片] 占位", 260, "图片理解"),
    DS_CHAT_EMOJI_ENABLE(ConfigFile.AI, "ds.chat.emoji.enable", ConfigType.BOOL, "true", true,
            "是否允许 AI 从运行目录 aichat/emojis 中选择表情发送", 262, "表情包"),
    DS_CHAT_EMOJI_MAX_LIST(ConfigFile.AI, "ds.chat.emoji.max_list", ConfigType.INT, "50", true,
            "最多向 AI 展示多少个表情名称", 263, "表情数量上限"),

    DS_CHAT_GROUP_WHITELIST(ConfigFile.AI, "ds.chat.group.whitelist", ConfigType.LIST, "", true,
            "启用 DeepSeek 聊天的群号白名单，逗号分隔；留空=所有群都不启用", 300, ControlMeta.groupSelect(true), "启用群白名单"),
    DS_CHAT_GROUP_TRIGGER_AT(ConfigFile.AI, "ds.chat.group.trigger.at", ConfigType.BOOL, "true", true,
            "群里被 @ 机器人时触发", 310, "@ 触发"),
    DS_CHAT_GROUP_TRIGGER_REPLY(ConfigFile.AI, "ds.chat.group.trigger.reply", ConfigType.BOOL, "true", true,
            "群里引用/回复机器人消息时触发", 320, "引用触发"),
    DS_CHAT_GROUP_TRIGGER_ROLE(ConfigFile.AI, "ds.chat.group.trigger.role", ConfigType.BOOL, "true", true,
            "角色卡触发词命中且语境指向机器人时触发", 330, "触发词触发"),
    DS_CHAT_GROUP_TRIGGER_CONTEXT_JUDGE(ConfigFile.AI, "ds.chat.group.trigger.context_judge", ConfigType.BOOL, "true", true,
            "触发词命中后是否做语境判定；关闭=命中即算提及", 340, "触发词语境判定"),
    DS_CHAT_GROUP_TRIGGER_ADDRESS_WORDS(ConfigFile.AI, "ds.chat.group.trigger.address_words", ConfigType.LIST,
            "你,您,在吗,出来,帮我,你觉得,你说,看看,怎么办,咋办", true,
            "语境判定用的呼叫词，与触发词共现时加强“在叫机器人”", 350, "呼叫词"),
    DS_CHAT_GROUP_TRIGGER_PREFIX(ConfigFile.AI, "ds.chat.group.trigger.prefix", ConfigType.STRING, "", true,
            "文本前缀触发，留空=关闭；例如 ds ", 360, "前缀触发"),
    DS_CHAT_GROUP_TRIGGER_KEYWORDS(ConfigFile.AI, "ds.chat.group.trigger.keywords", ConfigType.LIST, "", true,
            "全局补充触发词，与角色卡触发词叠加", 370, "补充触发词"),
    DS_CHAT_GROUP_ROLES(ConfigFile.AI, "ds.chat.group.roles", ConfigType.LIST, "", true,
            "群角色映射，格式 群号=角色名，多个逗号分隔；优先于全局角色", 380, "群角色映射"),
    DS_CHAT_GROUP_TRIGGER_RANDOM_PERCENT(ConfigFile.AI, "ds.chat.group.trigger.random_percent", ConfigType.INT, "0", true,
            "每条群消息随机接话概率 0~100；0=关闭", 390, "随机接话概率"),
    DS_CHAT_GROUP_AMBIENT_SIZE(ConfigFile.AI, "ds.chat.group.ambient_size", ConfigType.INT, "20", true,
            "注入模型的环境上下文条数", 400, "群聊上下文条数"),
    DS_CHAT_GROUP_MIN_REPLY_INTERVAL_MS(ConfigFile.AI, "ds.chat.group.min_reply_interval_ms", ConfigType.INT, "3000", true,
            "同一群两次回复的最小间隔，单位毫秒", 410, "群回复间隔(毫秒)"),
    DS_CHAT_GROUP_MAX_REPLIES_PER_MINUTE(ConfigFile.AI, "ds.chat.group.max_replies_per_minute", ConfigType.INT, "6", true,
            "同一群每分钟最多回复次数", 420, "每分钟回复上限"),
    DS_CHAT_GROUP_USER_COOLDOWN_MS(ConfigFile.AI, "ds.chat.group.user_cooldown_ms", ConfigType.INT, "10000", true,
            "同一用户连续触发的冷却时间，单位毫秒", 430, "用户冷却(毫秒)"),
    DS_CHAT_GROUP_MENTION_DELAY_MIN_MS(ConfigFile.AI, "ds.chat.group.mention_delay_min_ms", ConfigType.INT, "5000", true,
            "被直接叫到后的最小等待，单位毫秒", 440, "提及等待下限(毫秒)"),
    DS_CHAT_GROUP_MENTION_DELAY_MAX_MS(ConfigFile.AI, "ds.chat.group.mention_delay_max_ms", ConfigType.INT, "15000", true,
            "被直接叫到后的最大等待，单位毫秒", 450, "提及等待上限(毫秒)"),
    DS_CHAT_GROUP_MENTION_DELAY_CAP_MS(ConfigFile.AI, "ds.chat.group.mention_delay_cap_ms", ConfigType.INT, "30000", true,
            "提及等待窗口的总上限，单位毫秒", 460, "提及等待总上限(毫秒)"),
    DS_CHAT_GROUP_AT_ONLY_DELAY_MIN_MS(ConfigFile.AI, "ds.chat.group.at_only_delay_min_ms", ConfigType.INT, "15000", true,
            "纯 @ 无文本的最小等待，单位毫秒", 470, "纯@等待下限(毫秒)"),
    DS_CHAT_GROUP_AT_ONLY_DELAY_MAX_MS(ConfigFile.AI, "ds.chat.group.at_only_delay_max_ms", ConfigType.INT, "25000", true,
            "纯 @ 无文本的最大等待，单位毫秒", 480, "纯@等待上限(毫秒)"),

    DS_CHAT_PRIVATE_ENABLE(ConfigFile.AI, "ds.chat.private.enable", ConfigType.BOOL, "false", true,
            "私聊 DeepSeek 聊天总开关", 500, "私聊开关"),
    DS_CHAT_PRIVATE_ROLES(ConfigFile.AI, "ds.chat.private.roles", ConfigType.LIST, "", true,
            "私聊角色映射，格式 QQ号=角色名，多个逗号分隔；优先于全局角色", 510, "私聊角色映射"),
    DS_CHAT_PRIVATE_MIN_REPLY_INTERVAL_MS(ConfigFile.AI, "ds.chat.private.min_reply_interval_ms", ConfigType.INT, "1000", true,
            "同一私聊两次回复的最小间隔，单位毫秒", 520, "私聊回复间隔(毫秒)"),
    DS_CHAT_DEBOUNCE_MIN_MS(ConfigFile.AI, "ds.chat.debounce.min_ms", ConfigType.INT, "2000", true,
            "连续消息合并窗口下限，单位毫秒", 530, "合并窗口下限(毫秒)"),
    DS_CHAT_DEBOUNCE_MAX_MS(ConfigFile.AI, "ds.chat.debounce.max_ms", ConfigType.INT, "6000", true,
            "连续消息合并窗口上限，单位毫秒；0=关闭合并", 540, "合并窗口上限(毫秒)"),
    DS_CHAT_DEBOUNCE_MAX_WAIT_MS(ConfigFile.AI, "ds.chat.debounce.max_wait_ms", ConfigType.INT, "15000", true,
            "单轮合并的总等待上限，单位毫秒", 550, "合并总等待(毫秒)"),

    DS_CHAT_MESSAGE_MAX_COUNT(ConfigFile.AI, "ds.chat.message.max_count", ConfigType.INT, "4", true,
            "单轮最多发送的消息条数", 600, "单轮最多条数"),
    DS_CHAT_MESSAGE_MAX_CHARS(ConfigFile.AI, "ds.chat.message.max_chars", ConfigType.INT, "300", true,
            "单条消息最大字符数", 610, "单条字数上限"),
    DS_CHAT_MESSAGE_MAX_DELAY_MS(ConfigFile.AI, "ds.chat.message.max_delay_ms", ConfigType.INT, "5000", true,
            "单条消息最大延迟，单位毫秒", 620, "单条最大延迟(毫秒)"),
    DS_CHAT_MESSAGE_FIRST_DELAY_MS(ConfigFile.AI, "ds.chat.message.first_delay_ms", ConfigType.INT, "300", true,
            "第一条消息的默认延迟，单位毫秒", 630, "首条延迟(毫秒)"),
    DS_CHAT_MESSAGE_TOTAL_TIMEOUT_MS(ConfigFile.AI, "ds.chat.message.total_timeout_ms", ConfigType.INT, "30000", true,
            "一轮发送的总时长上限，单位毫秒", 640, "发送总时长(毫秒)"),

    DS_CHAT_AGENT_ENABLE(ConfigFile.AI, "ds.chat.agent.enable", ConfigType.BOOL, "true", true,
            "是否允许模型通过 JSON call 调用白名单工具", 700, "工具调用"),
    DS_CHAT_AGENT_MAX_STEPS(ConfigFile.AI, "ds.chat.agent.max_steps", ConfigType.INT, "2", true,
            "一轮内最多工具调用轮数", 710, "工具轮数上限"),
    DS_CHAT_AGENT_TOOLS(ConfigFile.AI, "ds.chat.agent.tools", ConfigType.LIST, "group_history,member_info,memory_append,memory_query,memory_forget,web_search,reply_message", true,
            "可调用工具白名单，逗号分隔", 720, "工具白名单"),
    DS_CHAT_AGENT_TOOL_TIMEOUT_MS(ConfigFile.AI, "ds.chat.agent.tool_timeout_ms", ConfigType.INT, "5000", true,
            "单个工具执行超时，单位毫秒", 730, "工具超时(毫秒)"),
    DS_CHAT_AGENT_MAX_RESULT_CHARS(ConfigFile.AI, "ds.chat.agent.max_result_chars", ConfigType.INT, "2000", true,
            "工具结果注入模型前的截断字符数", 740, "工具结果字数上限"),
    DS_CHAT_AGENT_CALLS_PER_TURN(ConfigFile.AI, "ds.chat.agent.calls_per_turn", ConfigType.INT, "2", true,
            "单轮最多工具调用次数", 750, "单轮调用上限"),
    DS_CHAT_AGENT_CALLS_PER_MINUTE(ConfigFile.AI, "ds.chat.agent.calls_per_minute", ConfigType.INT, "6", true,
            "单会话每分钟最多工具调用次数", 760, "每分钟调用上限"),
    DS_CHAT_SEARCH_ENABLE(ConfigFile.AI, "ds.chat.search.enable", ConfigType.BOOL, "true", true,
            "是否启用联网搜索工具 web_search（DeepSeek 官方 Search API，按成功请求计费）", 770, "联网搜索"),
    DS_CHAT_SEARCH_MAX_RESULTS(ConfigFile.AI, "ds.chat.search.max_results", ConfigType.INT, "5", true,
            "联网搜索默认返回条数，1~10", 780, "搜索结果条数"),
    DS_CHAT_SEARCH_TIMEOUT_MS(ConfigFile.AI, "ds.chat.search.timeout_ms", ConfigType.INT, "8000", true,
            "联网搜索请求超时，单位毫秒", 790, "搜索超时(毫秒)"),

    DS_CHAT_PERSISTENCE_ENABLE(ConfigFile.AI, "ds.chat.persistence.enable", ConfigType.BOOL, "true", true,
            "是否把会话消息落库", 800, "会话落库"),
    DS_CHAT_PERSISTENCE_MAX_MESSAGES_PER_SESSION(ConfigFile.AI, "ds.chat.persistence.max_messages_per_session", ConfigType.INT, "200", true,
            "每个会话保留的消息条数", 810, "每会话消息条数"),
    DS_CHAT_CLEANUP_RETENTION_DAYS(ConfigFile.AI, "ds.chat.cleanup.retention_days", ConfigType.INT, "30", true,
            "消息/用量数据保留天数", 820, "数据保留天数"),
    DS_CHAT_BALANCE_REFRESH_MINUTES(ConfigFile.AI, "ds.chat.balance.refresh_minutes", ConfigType.INT, "10", true,
            "官方余额刷新间隔，0=不自动刷新", 830, "余额刷新间隔(分钟)"),

    // ============================ JM漫画 ============================
    // 密码相关默认值与 JmcomicService.JM_DEFAULT_PASSWORD 保持一致，域名默认值来自 JmLineCatalog
    JM_PASSWORD_MODE(ConfigFile.JM, "jm.password.mode", ConfigType.STRING, "jmid", true,
            "zip与pdf共用的密码来源。jmid=使用本子JM号的后三位数字作为密码（默认，不足三位则整个JM号；便于手输）；fixed=使用下方固定密码。" +
                    "注意：只影响之后新生成/重新生成的zip与pdf，已存在的文件密码不会改变",
            10, ControlMeta.radio("jmid:使用JM号后三位,fixed:固定密码"), "密码模式"),
    JM_PASSWORD_FIXED(ConfigFile.JM, "jm.password.fixed", ConfigType.SECRET, "1234", true,
            "zip与pdf共用的固定密码，仅当密码模式=固定密码时生效；留空则回落到默认密码1234", 20, "固定密码"),
    JM_DOWNLOAD_THREADS(ConfigFile.JM, "jm.download.threads", ConfigType.INT, "0", true,
            "下载本子时线程数量，未配置、0或小于0则等于CPU逻辑核心数量", 30, "下载线程数"),
    JM_OPERATION_PARALLEL_ENABLED(ConfigFile.JM, "jm.operation.parallel.enabled", ConfigType.BOOL, "false", true,
            "JM漫画操作是否允许不同JM ID并发执行，true表示开启并发执行", 40, "允许多JM并发"),
    JM_ALBUM_NAME_MAX_LENGTH(ConfigFile.JM, "jm.album.name_max_length", ConfigType.INT, "150", true,
            "jm本子文件夹名称的最大长度（bytes.length而非字符个数，不含_JM{id}后缀），本子名会作为文件夹名使用，需小于255", 50,
            "本子文件夹名最大长度"),
    JM_API_DOMAIN(ConfigFile.JM, "jm.api_domain", ConfigType.STRING, JmLineCatalog.DEFAULT_API_HOST, true,
            "JM API域名（本子详情/搜索/章节清单走的线路）。候选项来自 JM 线路清单，可点「测速」看各线路延迟后选最快的",
            60, ControlMeta.selectWithProbe(JmLineCatalog.Kind.API.code(), JmLineCatalog.apiControlOptions()), "API域名"),
    JM_IMAGE_DOMAIN(ConfigFile.JM, "jm.image_domain", ConfigType.STRING, JmLineCatalog.DEFAULT_IMAGE_HOST, true,
            "JM 图片域名（章节图片与封面走的图片CDN）。候选项来自 JM 线路清单，可点「测速」看各图源延迟后选最快的",
            65, ControlMeta.selectWithProbe(JmLineCatalog.Kind.IMAGE.code(), JmLineCatalog.imageControlOptions()), "图片域名"),
    JM_SEARCH_RESULT_IMAGE_MODE(ConfigFile.JM, "jm.search_result.image_mode", ConfigType.BOOL, "false", true,
            "JM搜索结果是否以图片方式发送，true表示以图片发送搜索结果，false表示合并转发消息发送", 70, "搜索结果以图片发送"),
    JM_SEARCH_RESULT_LIMIT(ConfigFile.JM, "jm.search_result.limit", ConfigType.INT, "12", true,
            "JM搜索结果返回条数上限；无效或小于等于0时：仅发送12条结果", 80, "搜索结果条数上限"),
    JM_SEARCH_HISTORY_LIMIT(ConfigFile.JM, "jm.search.history.limit", ConfigType.INT, "20", true,
            "JM在线搜索历史保存条数，超出后自动删除最旧的记录；无效或小于等于0时不保存历史", 90, "搜索历史保存条数"),
    JM_REQUEST_ALBUM_RETRY(ConfigFile.JM, "jm.request.album.retry", ConfigType.INT, "0", true,
            "请求本子详情(/album)接口遇到网络超时最大重试次数，0=不重试", 100, "本子详情重试次数"),
    JM_REQUEST_SEARCH_RETRY(ConfigFile.JM, "jm.request.search.retry", ConfigType.INT, "0", true,
            "JM搜索(/search)接口遇到网络超时最大重试次数，0=不重试", 110, "搜索接口重试次数"),
    JM_REQUEST_CHAPTER_RETRY(ConfigFile.JM, "jm.request.chapter.retry", ConfigType.INT, "0", true,
            "请求章节详情(/chapter)接口遇到网络超时最大重试次数，0=不重试", 120, "章节详情重试次数"),
    JM_IMAGE_ENCRYPT_ENABLED(ConfigFile.JM, "jm.image.encrypt.enabled", ConfigType.BOOL, "true", true,
            "JM漫画图片和封面是否加密保存到本地服务器，true=加密；仅影响新下载的文件，历史明文图片仍可正常读取", 130, "图片加密开关"),
    JM_IMAGE_ENCRYPT_PREFIX_KB(ConfigFile.JM, "jm.image.encrypt.prefix.kb", ConfigType.INT, "32", true,
            "JM图片加密字节数（KB）：0=整图加密，大于0=仅加密文件前N KB；仅影响新下载的文件", 140, "图片加密前缀(KB)"),
    JM_IMAGE_COMPRESS_ENABLED(ConfigFile.JM, "jm.image.compress.enabled", ConfigType.BOOL, "true", true,
            "JM漫画图片解扰后是否重新压缩：true=有损WebP q85 / PDF内嵌JPEG q90，false=无损WebP q100 / PDF无损内嵌。只影响需要解扰的webp；未加扰章节与jpg/gif原图按站点原始字节保存（不重编码）",
            150, "图片压缩开关"),

    // ============================ 站点地址 ============================
    // ThirdPartyURL 中的地址常量已迁移到这里，除 identimg（识图，见 searchimg.properties）外
    URL_CONF_AGEFANS(ConfigFile.URL, "url_conf.agefans", ConfigType.STRING, "https://www.agemys.vip", true,
            "agefans网站地址，用于今日新番功能，末尾不需斜杠。备用：https://www.age.tv https://www.agemys.net", 10, "agefans站点地址"),
    URL_CONF_BT_SEARCH(ConfigFile.URL, "url_conf.bt_search", ConfigType.STRING, "http://www.eclzz.bio", true,
            "磁力搜索网站地址，用于bt搜索功能，末尾不需斜杠", 20, "磁力搜索站点地址"),
    URL_CONF_BTBTLA_SEARCH(ConfigFile.URL, "url_conf.btbtla_search", ConfigType.STRING, "https://www.btbtla.com", true,
            "bt影视搜索站点地址", 30, "bt影视搜索站点地址"),
    URL_CONF_CILIGOU_ENTRY(ConfigFile.URL, "url_conf.ciligou_entry", ConfigType.STRING, "https://ciligou.net", true,
            "磁力狗入口站点地址，用于解析实际搜索站点地址，末尾不需斜杠", 35, "磁力狗入口站点地址"),
    URL_CONF_CILIGOU_SEARCH(ConfigFile.URL, "url_conf.ciligou_search", ConfigType.STRING, "https://clg67.top", true,
            "磁力狗搜索站点地址，入口地址解析失败时使用，末尾不需斜杠", 36, "磁力狗搜索站点地址"),
    URL_CONF_QINGYUNKE_AI_CHAT(ConfigFile.URL, "url_conf.qingyunke_ai_chat", ConfigType.STRING,
            "http://api.qingyunke.com/api.php", true, "青云客ai聊天接口", 40, "青云客ai聊天接口"),
    URL_CONF_BILIBILI_BULLET_CHAR(ConfigFile.URL, "url_conf.bilibili_bullet_char", ConfigType.STRING,
            "https://api.bilibili.com/x/v1/dm/list.so", true, "b站获取弹幕接口", 50, "b站获取弹幕接口"),
    URL_CONF_BILIBILI_PLAYER_CID(ConfigFile.URL, "url_conf.bilibili_player_cid", ConfigType.STRING,
            "https://api.bilibili.com/x/player/pagelist", true, "b站获取cid接口", 60, "b站获取cid接口"),
    URL_CONF_BILIBILI_LIVE_STATUS(ConfigFile.URL, "url_conf.bilibili_live_status", ConfigType.STRING,
            "https://api.live.bilibili.com/room/v1/Room/get_status_info_by_uids", true,
            "b站根据uid批量获取直播间状态接口", 70, "b站直播状态接口"),
    URL_CONF_LOLICON(ConfigFile.URL, "url_conf.lolicon", ConfigType.STRING, "https://api.lolicon.app/setu/v2", true,
            "lolicon图片接口，用于pixiv下载任务", 80, "lolicon图片接口"),
    URL_CONF_WHATS_LINK(ConfigFile.URL, "url_conf.whats_link", ConfigType.STRING,
            "https://whatslink.info/api/v1/link", true, "磁力链接预览接口", 90, "磁力链接预览接口"),
    URL_CONF_WHATS_LINK_BLUR_SIGMA(ConfigFile.URL, "url_conf.whats_link.blur.sigma", ConfigType.STRING,
            "4.0", true,
            "磁力链接预览图在群聊中的高斯模糊强度（标准差，单位像素），越大越模糊；0或小于0表示不模糊；私聊不受影响", 91,
            "磁力预览图模糊强度"),
    URL_CONF_NEWS_163(ConfigFile.URL, "url_conf.news_163", ConfigType.STRING,
            "http://c.m.163.com/nc/article/headline/T1348647853363/0-40.html", true, "网易新闻头条接口", 100, "网易新闻头条接口"),
    URL_CONF_NETEASE_SEARCH_MUSIC(ConfigFile.URL, "url_conf.netease_search_music", ConfigType.STRING,
            "http://music.163.com/weapi/cloudsearch/get/web", true, "网易云搜索歌曲接口", 110, "网易云搜索歌曲接口"),

    // ============================ 数据库 ============================
    // 数据源配置的真源。application*.yml 里的 spring.datasource 会被
    // SqliteDataSourceInitAspect 用这里的值覆盖（见该类注释）
    DATABASE_URL(ConfigFile.DATABASE, "spring.datasource.dynamic.datasource.master.url", ConfigType.STRING,
            "jdbc:sqlite::resource:data/haruhibot_server.db?journal_mode=WAL&synchronous=NORMAL", false,
            "sqlite数据库jdbc url，支持绝对路径，修改后需重启", 10, "数据库连接URL"),
    DATABASE_DRIVER_CLASS_NAME(ConfigFile.DATABASE,
            "spring.datasource.dynamic.datasource.master.driver-class-name",
            ConfigType.STRING, "org.sqlite.JDBC", false, "数据库驱动类名，修改后需重启", 20, "数据库驱动类名"),
    DATABASE_DRUID_VALIDATION_QUERY(ConfigFile.DATABASE,
            "spring.datasource.dynamic.datasource.master.druid.validation-query", ConfigType.STRING, "SELECT 1", false,
            "druid连接校验语句，修改后需重启", 30, "Druid连接校验语句"),
    DATABASE_DRUID_FILTERS(ConfigFile.DATABASE,
            "spring.datasource.dynamic.datasource.master.druid.filters", ConfigType.STRING, "stat", false,
            "druid过滤器（可多选，保存时逗号拼接），修改后需重启", 40,
            ControlMeta.checkboxGroup("stat,wall,log4j,slf4j"), "Druid过滤器"),
    DATABASE_DRUID_TEST_ON_BORROW(ConfigFile.DATABASE,
            "spring.datasource.dynamic.datasource.master.druid.test-on-borrow", ConfigType.BOOL, "false", false,
            "druid取连接时是否校验，修改后需重启", 50, "Druid取连接校验"),
    DATABASE_DRUID_TEST_ON_RETURN(ConfigFile.DATABASE,
            "spring.datasource.dynamic.datasource.master.druid.test-on-return", ConfigType.BOOL, "false", false,
            "druid归还连接时是否校验，修改后需重启", 60, "Druid归还连接校验"),
    DATABASE_DRUID_POOL_PREPARED_STATEMENTS(ConfigFile.DATABASE,
            "spring.datasource.dynamic.datasource.master.druid.pool-prepared-statements", ConfigType.BOOL, "false",
            false, "druid是否缓存PreparedStatement，修改后需重启", 70, "Druid缓存PreparedStatement"),
    DATABASE_DRUID_MAX_ACTIVE(ConfigFile.DATABASE,
            "spring.datasource.dynamic.datasource.master.druid.max-active", ConfigType.INT, "5", false,
            "druid最大连接数，修改后需重启", 80, "Druid最大连接数"),

    // ============================ 聊天记录 ============================
    CHAT_RECORD_RAW_COMPRESS(ConfigFile.CHAT_RECORD, "db.chat_extend.raw_compress", ConfigType.BOOL, "true", true,
            "是否对聊天记录扩展表raw消息压缩存储", 10, "聊天记录压缩存储"),

    // ============================ 词云 ============================
    WORD_CLOUD_GROUP_SEGMENT_STRATEGY(ConfigFile.WORDCLOUD, "wordcloud.segment.strategy.group", ConfigType.STRING, "hanlp", true,
            "群词云分词策略：hanlp=本地HanLP（默认）；hanlp2=HanLP 2.x RESTful；mmseg=mmseg4j（旧版）；deepseek=DeepSeek（需配置ds.api.key，按批调用模型输出json分词）；repeat=本地重复子串提取（全语料重复部分最长优先切分，无长度上限）。修改后下一次生成词云即时生效",
            10, ControlMeta.radio("hanlp:本地HanLP（默认）,hanlp2:HanLP 2.x RESTful,mmseg:mmseg4j（旧版）,deepseek:DeepSeek,repeat:重复子串提取（本地）"), "群词云分词策略"),
    WORD_CLOUD_BULLET_SEGMENT_STRATEGY(ConfigFile.WORDCLOUD, "wordcloud.segment.strategy.bilibili", ConfigType.STRING, "hanlp", true,
            "弹幕词云分词策略：hanlp=本地HanLP（默认）；hanlp2=HanLP 2.x RESTful；mmseg=mmseg4j（旧版）；deepseek=DeepSeek（需配置ds.api.key，按批调用模型输出json分词）；repeat=本地重复子串提取（全语料重复部分最长优先切分，无长度上限）。修改后下一次生成词云即时生效",
            20, ControlMeta.radio("hanlp:本地HanLP（默认）,hanlp2:HanLP 2.x RESTful,mmseg:mmseg4j（旧版）,deepseek:DeepSeek,repeat:重复子串提取（本地）"), "弹幕词云分词策略"),
    WORD_CLOUD_CUSTOM_WORDS(ConfigFile.WORDCLOUD, "wordcloud.segment.custom_words", ConfigType.LIST, "", true,
            "本地HanLP策略自定义词典，多个用逗号分隔，用于补充群聊/弹幕专有词（游戏名、角色名、新梗等）；仅hanlp策略生效，修改后即时生效",
            30, "自定义词典"),
    WORD_CLOUD_HANLP_RESTFUL_URL(ConfigFile.WORDCLOUD, "wordcloud.hanlp.restful.url", ConfigType.STRING, "https://www.hanlp.com/api", true,
            "HanLP 2.x RESTful接口地址（base url，程序自动追加/parse）；使用官方服务保持默认，自建服务可改成本地地址；选择hanlp2策略时生效",
            40, "HanLP 2.x RESTful接口地址"),
    WORD_CLOUD_HANLP_RESTFUL_AUTH(ConfigFile.WORDCLOUD, "wordcloud.hanlp.restful.auth", ConfigType.SECRET, "", true,
            "HanLP 2.x RESTful接口apikey（auth），选择hanlp2策略时必填。申请地址：https://bbs.hanlp.com/t/hanlp2-1-restful-api/53 （或登录 https://www.hanlp.com 注册并完成个人认证后在个人中心获取）",
            50, "HanLP 2.x RESTful API Key"),
    WORD_CLOUD_DEEPSEEK_INPUT_BATCH_MAX_CHARS(ConfigFile.WORDCLOUD, "wordcloud.ds.input.batch.max_chars", ConfigType.INT, "1200", true,
            "DeepSeek分词输入：单次请求最多提交的总字符数（归一化、去重后所有文本字符数之和，单条超长文本会按该值自动切片），仅在策略选择deepseek时生效",
            60, "DeepSeek分词输入：单批字符数"),
    WORD_CLOUD_DEEPSEEK_OUTPUT_MAX_TOKENS(ConfigFile.WORDCLOUD, "wordcloud.ds.output.max_tokens", ConfigType.INT, "2048", true,
            "DeepSeek分词输出：单次请求模型最多生成的token数；过小会因输出截断触发拆批重试，仅在策略选择deepseek时生效",
            90, "DeepSeek分词输出：Token上限"),
    WORD_CLOUD_DEEPSEEK_TEMPERATURE(ConfigFile.WORDCLOUD, "wordcloud.ds.temperature", ConfigType.STRING, "0", true,
            "DeepSeek分词采样温度（0~2，越低越稳定）；配置后该策略强制关闭思考模式，仅在策略选择deepseek时生效",
            100, "DeepSeek分词采样温度"),
    WORD_CLOUD_REPEAT_MAX_CHARS(ConfigFile.WORDCLOUD, "wordcloud.repeat.max_chars", ConfigType.INT, "1000000", true,
            "重复子串分词策略参与处理的最大归一化字符数，超出上限的后续语料会被忽略并记录告警；0表示不限制；仅在策略选择repeat时生效",
            110, "重复子串分词最大字符数"),
    ;
    /** 所属文件 */
    private final ConfigFile file;
    /** 配置key */
    private final String key;
    /** 值类型 */
    private final ConfigType type;
    /** 默认值 */
    private final String defaultValue;
    /** 是否可热更新（修改后无需重启即可生效） */
    private final boolean hot;
    /** 说明 */
    private final String remark;
    /** 前端展示排序 */
    private final int sort;
    /** 前端控件元数据（不声明时按值类型取默认控件） */
    private final ControlMeta control;
    /** 前端展示名 */
    private final String displayName;

    /**
     * @param displayName 前端展示名，必填
     */
    ConfigKey(ConfigFile file, String key, ConfigType type, String defaultValue, boolean hot, String remark,
              int sort, String displayName) {
        this(file, key, type, defaultValue, hot, remark, sort, null, displayName);
    }

    /**
     * @param control     前端控件；传 null 表示按值类型取默认控件（BOOL→开关、LIST→多选下拉、其余→输入框）
     * @param displayName 前端展示名，必填
     */
    ConfigKey(ConfigFile file, String key, ConfigType type, String defaultValue, boolean hot, String remark,
              int sort, ControlMeta control, String displayName) {
        this.file = file;
        this.key = key;
        this.type = type;
        this.defaultValue = defaultValue == null ? "" : defaultValue;
        this.hot = hot;
        this.remark = remark;
        this.sort = sort;
        this.control = control == null ? ControlMeta.of(type) : control;
        this.displayName = displayName;
    }

    /** key -> 配置项；同一属性名可以出现在不同文件（如 dev/prod 的日志级别），此时取第一个 */
    private static final Map<String, ConfigKey> KEY_MAP;

    /** (文件, key) -> 配置项 */
    private static final Map<String, ConfigKey> FILE_KEY_MAP;

    static {
        Map<String, ConfigKey> map = new LinkedHashMap<>();
        Map<String, ConfigKey> fileKeyMap = new LinkedHashMap<>();
        for (ConfigKey value : values()) {
            map.putIfAbsent(value.key, value);
            String fileKey = value.file.getFileName() + "#" + value.key;
            ConfigKey exist = fileKeyMap.put(fileKey, value);
            if (exist != null) {
                throw new IllegalStateException("同一文件内配置key重复：" + fileKey
                        + " -> " + exist.name() + " / " + value.name());
            }
        }
        KEY_MAP = Collections.unmodifiableMap(map);
        FILE_KEY_MAP = Collections.unmodifiableMap(fileKeyMap);
    }

    /**
     * 根据key查找配置项，找不到返回null
     */
    public static ConfigKey of(String key) {
        return key == null ? null : KEY_MAP.get(key.trim());
    }

    /**
     * 按"文件 + key"查找配置项，用于同名属性出现在多个文件里的场景
     */
    public static ConfigKey of(ConfigFile file, String key) {
        if (file == null || key == null) {
            return null;
        }
        return FILE_KEY_MAP.get(file.getFileName() + "#" + key.trim());
    }

    /**
     * 该key是否被多个文件声明
     */
    public static boolean isAmbiguous(String key) {
        if (key == null) {
            return false;
        }
        String k = key.trim();
        long count = Arrays.stream(values()).filter(e -> e.key.equals(k)).count();
        return count > 1;
    }

    public static List<ConfigKey> of(ConfigFile file) {
        return Arrays.stream(values()).filter(e -> e.file == file).toList();
    }
}
