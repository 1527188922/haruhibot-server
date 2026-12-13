# 企业微信接收消息回调（用于配置企业可信IP）

> 面向操作者的配置步骤（注册企业微信、关注微信插件、让普通微信收到消息）见 [wecom-tutorial.md](wecom-tutorial.md)。本文只讲回调端点本身。

## 背景

2022-09-19 之后新建的自建应用，企业微信要求**先设置可信域名或接收消息服务器 URL，才允许配置「企业可信IP」**，只有白名单内的 IP 才能调用接口发消息。

- 企业**已认证**：只能配可信域名，且域名备案主体要与企业主体一致或有关联；
- 企业**未认证**：可以先配置「公网 IP 形式的接收消息服务器 URL」，通过验证后再配可信 IP。

本项目实现了后者的回调端点：`http://{公网IP}:{端口}/api/wecom/callback`，它接收企业微信的 GET 归属验证，验签并解密 `echostr` 后原样返回明文。

## 前置条件

1. 服务器有**公网 IP**（或公网可达的端口映射），企业微信能访问到；
2. 防火墙/安全组放行本服务端口（默认 8090）；
3. 企业微信侧已创建自建应用，拿到 CorpId、AgentId、Secret。

## 配置步骤

### 1. 填写本地配置

编辑运行目录下的 `config/notify.properties`（企业微信与推送渠道共用一个文件）：

```properties
wecom.corp-id=wwxxxxxxxx
wecom.agent-id=1000002
wecom.secret=你的应用Secret

wecom.callback.enabled=true
wecom.callback.token=自定义任意字符串
wecom.callback.aes-key=43位的EncodingAESKey
```

`wecom.callback.token` 与 `wecom.callback.aes-key` 先自己填，稍后要在企业微信后台填**一模一样的值**。AESKey 建议在企业微信后台点「随机获取」后复制过来。

配置支持热更新，保存后无需重启；若不确定，重启一次最稳。

### 2. 本地自检端点可达

用浏览器或 curl 访问（不带参数）：

```bash
curl -i "http://127.0.0.1:8090/api/wecom/callback"
```

应返回 `200` 和 `ok`，说明路由通了。再从公网访问一次，确认企业微信能到达这个地址。

### 3. 在企业微信后台填写回调

企业微信管理后台 → 应用管理 → 自建 → 你的应用 → **接收消息** → 设置 API 接收：

| 字段 | 填写内容 |
|---|---|
| URL | `http://{公网IP}:{端口}/api/wecom/callback` |
| Token | 与 `wecom.callback.token` 完全一致 |
| EncodingAESKey | 与 `wecom.callback.aes-key` 完全一致 |

点保存时，企业微信会立即向该 URL 发一次 GET 验证。

- 通过：提示保存成功；
- 失败：检查 Token/AESKey 是否一致、URL 是否公网可达、日志里 `回调URL验证未通过` 的原因。

服务日志出现下面这行表示验证成功：

```
回调URL验证通过，可前往企业微信后台配置企业可信IP
```

### 4. 配置企业可信IP

回到应用详情页 → 开发者接口 → **企业可信IP**，填入**服务器出口 IP**（不是访问者的 IP）。保存后十几秒生效，无需重新获取 token。

### 5. 验证发消息

```bash
curl -X POST "http://{你的服务}/api/wecom/push/test" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  -d "key=你的回调Token&content=测试消息"
```

返回 `errcode=0` 且企业微信/微信插件收到消息，即全链路打通。

> 该接口用回调 Token 作为调用口令，仅用于联调。若不需要，可删除 `WeComTestController`。

## 配置项说明

| 配置项 | 类型 | 说明 |
|---|---|---|
| `wecom.corp-id` | STRING | 企业ID，我的企业-企业信息-页面最底部 |
| `wecom.agent-id` | STRING | 自建应用 AgentId，纯数字 |
| `wecom.secret` | SECRET | 自建应用 Secret |
| `wecom.callback.enabled` | BOOL | 是否启用回调端点，关闭时返回 404 |
| `wecom.callback.token` | SECRET | 回调 Token，同时作为联调接口口令 |
| `wecom.callback.aes-key` | SECRET | 43 位 EncodingAESKey |
| `wecom.push.enabled` | BOOL | 是否启用应用消息推送（掉线通知使用） |
| `wecom.push.to` | STRING | 接收人 UserID，多个用竖线分隔；`@all` 为所有人 |
| `wecom.push.msgtype` | STRING | `text` / `markdown`，默认 `text`。微信插件不支持 markdown，普通微信接收时必须用 `text` |

## 消息类型限制（重要）

**微信插件（普通微信里的「我的企业」）不支持 `markdown` 类型的应用消息**，这是企业微信的官方限制，不是配置错误。

| 消息类型 | 企业微信 App | 普通微信（微信插件） |
|---|---|---|
| `text` | ✅ 正常 | ✅ 正常 |
| `markdown` | ✅ 正常渲染 | ❌ 提示「暂不支持此消息类型，请在企业微信中查看」 |
| `textcard` / `news` / `mpnews` | ✅ | ✅（markdown 是唯一不支持的主流类型） |
| `template_card` / `miniprogram_notice` | ✅ | ❌ 不支持 |

所以**需要在普通微信里看的告警，正文一律用纯文本**：不用 `**加粗**`、`# 标题`、`> 引用`，靠换行、空行、`【】`、`•` 分隔即可。`text` 类型同样支持换行（`\n`）和 emoji，上限 2048 字节。

`wecom.push.msgtype` 默认就是 `text`；如果只在企业微信 App 里看，可以改成 `markdown` 换取更好的排版。

## 常见问题

| 现象 | 原因 |
|---|---|
| 后台保存 URL 提示失败，日志无记录 | 公网访问不到，检查安全组、端口、是否被反代拦截 |
| 日志 `签名不匹配` | Token 与后台填写的不一致 |
| 日志 `receiveId 不匹配` | `wecom.corp-id` 填错，或填的是其他企业的 CorpId |
| 日志 `补位非法` | EncodingAESKey 不一致或长度不是 43 位 |
| 发消息返回 60020 | 调用方 IP 不在企业可信IP 中，或家宽 IP 变动 |
| 发消息返回 60011 | agentid 缺失或与 token 不匹配 |
| 企业微信 App 能收到，普通微信收不到 | ① 发的是 `markdown`，改 `text`；② 没关注微信插件；③ 微信插件里「接收应用消息」开关关了；④ 后台勾了「成员使用微信插件时需要使用企业微信客户端」；⑤ 手机端勾了「仅在企业微信中接收消息」 |

## 安全注意

- `wecom.callback.token` 同时保护回调与联调接口，泄露后可被用来给该应用发消息；
- Secret、AESKey 均为敏感配置，前端会脱敏展示，日志不打印明文；
- 回调端点只做验签解密与日志记录，不执行任何业务动作，反代层可额外加 IP 白名单。
