/**
 * 自定义回复的枚举文案与展示辅助。
 *
 * 取值与后端保持一致：
 * - cqType  ↔ CustomReplyTypeEnum（后端 /customReply/types 会给出全部取值、中文名与允许的扩展名）
 * - atBotMode ↔ AtBotModeEnum
 * - messageType 为空表示群聊+私聊都能触发
 *
 * 这里的 CQ_TYPE_OPTIONS 只作为"types 接口没拿到"时的兜底 + 图标来源，
 * 新增类型时不需要靠它去改校验逻辑（扩展名以后端为准）。
 */

/** 各类型的图标，纯展示用 */
const CQ_TYPE_ICONS = {
  text: 'el-icon-document',
  image: 'el-icon-picture-outline',
  video: 'el-icon-video-camera',
  record: 'el-icon-headset'
}

/** types 接口不可用时的兜底列表（不含扩展名，前端不做格式校验） */
export const CQ_TYPE_OPTIONS = [
  {value: 'text', label: '文本', icon: CQ_TYPE_ICONS.text},
  {value: 'image', label: '图片', icon: CQ_TYPE_ICONS.image},
  {value: 'video', label: '视频', icon: CQ_TYPE_ICONS.video},
  {value: 'record', label: '语音', icon: CQ_TYPE_ICONS.record}
]

/**
 * 用后端给的 types 生成类型选项（图标仍在本地映射）
 */
export function buildCqTypeOptions (types) {
  if (!Array.isArray(types) || !types.length) {
    return CQ_TYPE_OPTIONS
  }
  return types.map(item => ({
    value: item.value,
    label: item.label,
    icon: CQ_TYPE_ICONS[item.value] || 'el-icon-document',
    extensions: item.extensions || []
  }))
}

/**
 * 某个类型允许的扩展名（小写、不含点）；不知道时返回空数组 = 不校验
 */
export function extensionsOf (types, cqType) {
  if (!Array.isArray(types)) {
    return []
  }
  const item = types.find(o => o.value === cqType)
  return (item && item.extensions) || []
}


export const AT_BOT_MODE_OPTIONS = [
  {
    value: 'required',
    label: '必须@机器人',
    desc: '群里要 @机器人 再跟上文本才触发（默认，等价于旧版行为）'
  },
  {
    value: 'optional',
    label: '不要求@',
    desc: '@ 与不 @ 都能触发：群里直接说这句也会被接住'
  },
  {
    value: 'atAny',
    label: '必须@任意人',
    desc: '@机器人、@别人、@全体都能触发，但不能 @ 自己（原来「捏」这类必须先 @ 一个人的回复）'
  },
  {
    value: 'forbidden',
    label: '不能@机器人',
    desc: '消息里不能有任何 @，只吃纯文本；@了机器人或别人都不触发'
  }
]

export const MESSAGE_TYPE_OPTIONS = [
  {value: '', label: '群聊+私聊'},
  {value: 'group', label: '仅群聊'},
  {value: 'private', label: '仅私聊'}
]

/**
 * 状态开关：0 启用 / 1 禁用。
 * 取值就是库里的 deleted 列（字段名是历史遗留，实际作用已经改成启用开关）：
 * 禁用的数据只是不参与匹配，仍在列表里，随时可以改回启用。
 */
export const STATUS_OPTIONS = [
  {value: 0, label: '启用'},
  {value: 1, label: '禁用'}
]

/** 表格里 tag 的颜色 */
const CQ_TYPE_TAG_TYPES = {
  text: '',
  image: 'success',
  video: 'warning',
  record: 'danger'
}

const AT_BOT_TAG_TYPES = {
  required: 'danger',
  optional: 'success',
  atAny: 'warning',
  forbidden: 'info'
}

export function cqTypeLabel (value) {
  // 老数据 cq_type 为空等价 text
  return labelOf(CQ_TYPE_OPTIONS, value || 'text')
}

export function cqTypeTagType (value) {
  return CQ_TYPE_TAG_TYPES[value || 'text'] || ''
}

export function atBotModeLabel (value) {
  return labelOf(AT_BOT_MODE_OPTIONS, value || 'required')
}

export function atBotModeTagType (value) {
  return AT_BOT_TAG_TYPES[value || 'required'] || ''
}

export function atBotModeDesc (value) {
  const item = AT_BOT_MODE_OPTIONS.find(o => o.value === (value || 'required'))
  return item ? item.desc : ''
}

export function messageTypeLabel (value) {
  return labelOf(MESSAGE_TYPE_OPTIONS, value || '')
}

function labelOf (options, value) {
  const item = options.find(o => o.value === value)
  return item ? item.label : (value || '-')
}

/**
 * 本地文件对外的静态地址前缀：后端 WebServletConfig 把 /** 映射到程序目录，
 * 所以 customReply/xxx.png 可以直接用相对地址访问（开发环境由 devServer 代理）。
 */
const STATIC_PREFIX = '/customReply/'

/**
 * 取相对路径里的文件名
 */
export function fileBaseName (path) {
  if (!path) {
    return ''
  }
  return String(path).split(/[/\\]/).pop() || String(path)
}

/**
 * 本地文件的预览地址；没有本地文件（只有外链或文本）时返回空串。
 * 逐段 encode：uuid 文件名本身是 ASCII，但老数据可能是中文名。
 */
export function replyPreviewUrl (row) {
  if (!row || !row.relativePath) {
    return ''
  }
  const segments = String(row.relativePath).split(/[/\\]+/).filter(v => v)
  return STATIC_PREFIX + segments.map(encodeURIComponent).join('/')
}

/**
 * 字节数转文本，用于展示"文件多大 / 上限多少"
 */
export function formatBytes (bytes) {
  const size = Number(bytes) || 0
  if (size < 1024) {
    return size + 'B'
  }
  if (size < 1024 * 1024) {
    return Math.round(size / 1024) + 'KB'
  }
  return (Math.round(size / 1024 / 1024 * 10) / 10) + 'MB'
}

/**
 * 非文本类型的文件展示：本地相对路径显示文件名并标注来源，url 直接展示
 */
export function replyFileLabel (row) {
  if (!row) {
    return ''
  }
  if (row.relativePath) {
    return `本地 · ${fileBaseName(row.relativePath)}`
  }
  return row.url ? `网络 · ${row.url}` : '-'
}

/**
 * 群号串 -> 群号数组（编辑弹窗里用 group-select 多选，存库仍是逗号串）
 */
export function splitGroupIds (groupIds) {
  if (!groupIds) {
    return []
  }
  return String(groupIds)
    .split(',')
    .map(v => v.trim())
    .filter(v => v)
}

/**
 * 校验正则并模拟后端的"完全匹配"语义（Java 的 String.matches 等价于整段匹配）
 * @returns {string} 空串表示合法
 */
export function validateRegex (regex) {
  if (!regex || !String(regex).trim()) {
    return '正则表达式不能为空'
  }
  try {
    // eslint-disable-next-line no-new
    new RegExp(regex)
  } catch (e) {
    return '正则表达式不合法：' + e.message
  }
  return ''
}

/**
 * 用正则测试一条示例文本，规则与 bot 端一致：整段文本必须整体匹配
 */
export function testRegex (regex, text) {
  if (!regex || !text) {
    return false
  }
  try {
    return new RegExp('^(?:' + regex + ')$').test(text)
  } catch (e) {
    return false
  }
}
