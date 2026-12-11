/**
 * 新管理页（按正则分组）的展示辅助。
 *
 * 后端一个分组 = regex 相同的一批回复行：
 * - replyCount / enabledCount 是整组真实条数（筛选命中的也是整组）；
 * - cqTypes / messageTypes / atBotModes 是组内出现过的取值集合，多值即"配置混合"；
 * - 这些属性在库里是逐行存的，所以组级只能描述分布，不能当作可编辑的组属性。
 */
import { CQ_TYPE_OPTIONS, MESSAGE_TYPE_OPTIONS, cqTypeLabel } from './custom-reply';

export { cqTypeLabel };

/** 组状态（由条数推导，后端 status 筛选用这三个值） */
export const GROUP_STATUS_OPTIONS = [
  { value: 'all_on', label: '全部启用' },
  { value: 'partial', label: '部分启用' },
  { value: 'all_off', label: '全部禁用' }
];

/** 分组列表排序 */
export const GROUP_ORDER_OPTIONS = [
  { value: 'recent', label: '最近新增' },
  { value: 'regex', label: '正则 A-Z' },
  { value: 'replyCount', label: '回复数最多' }
];

/** 可批量修改的触发范围，比查询多一个 all（群聊+私聊，落库为 null） */
export const BATCH_MESSAGE_TYPE_OPTIONS = [
  { value: 'all', label: '群聊+私聊' },
  { value: 'group', label: '仅群聊' },
  { value: 'private', label: '仅私聊' }
];

/** 查询用的范围选项：没有"全部"，清空即不筛选 */
export const FILTER_MESSAGE_TYPE_OPTIONS = MESSAGE_TYPE_OPTIONS.filter(o => o.value);

export const BATCH_AT_BOT_OPTIONS = [
  { value: 'required', label: '必须@机器人' },
  { value: 'optional', label: '不要求@' },
  { value: 'atAny', label: '必须@任意人' },
  { value: 'forbidden', label: '不能@' }
];

export const BATCH_STATUS_OPTIONS = [
  { value: 0, label: '启用' },
  { value: 1, label: '禁用' }
];

const AT_BOT_SHORT_LABELS = {
  required: '必须@',
  optional: '不要求@',
  atAny: '必须@人',
  forbidden: '不能@'
};

const AT_BOT_TAG_TYPES = {
  required: 'danger',
  optional: 'success',
  atAny: 'warning',
  forbidden: 'info'
};

const MESSAGE_TYPE_LABELS = {
  '': '群聊+私聊',
  all: '群聊+私聊',
  group: '仅群聊',
  private: '仅私聊'
};

const CQ_TYPE_ICONS = {
  text: 'el-icon-document',
  image: 'el-icon-picture-outline',
  video: 'el-icon-video-camera',
  record: 'el-icon-headset'
};

/** 老数据 cq_type 为空等价 text */
export function rowType (row) {
  return (row && row.cqType) || 'text';
}

export function typeIcon (row) {
  return CQ_TYPE_ICONS[rowType(row)] || 'el-icon-document';
}

export function atBotShortLabel (value) {
  return AT_BOT_SHORT_LABELS[value || 'required'] || value;
}

export function atBotTagType (value) {
  return AT_BOT_TAG_TYPES[value || 'required'] || '';
}

export function messageTypeLabel (value) {
  return MESSAGE_TYPE_LABELS[value || ''] || value;
}

export function cqTypeTagType (value) {
  const map = { text: '', image: 'success', video: 'warning', record: 'danger' };
  return map[value || 'text'] || '';
}

/**
 * 组状态：全部禁用 / 全部启用 / 部分启用
 * 注意 enabledCount=0 时是 all_off 而不是 partial —— 这是最容易写错的一处
 */
export function groupStatusOf (group) {
  const total = Number(group && group.replyCount) || 0;
  const enabled = Number(group && group.enabledCount) || 0;
  if (enabled <= 0) {
    return 'all_off';
  }
  return enabled >= total ? 'all_on' : 'partial';
}

export function groupStatusLabel (status) {
  const item = GROUP_STATUS_OPTIONS.find(o => o.value === status);
  return item ? item.label : '未知';
}

export function groupStatusTagType (status) {
  return { all_on: 'success', partial: 'warning', all_off: 'danger' }[status] || 'info';
}

/**
 * 组内出现过的消息类型，如 "文本 / 图片"；老数据可能为空
 */
export function groupCqTypesText (group) {
  const list = (group && group.cqTypes) || [];
  if (!list.length) {
    return '文本';
  }
  return list.map(v => cqTypeLabel(v)).join(' / ');
}

/**
 * 分布统计：把明细行里某个字段的取值聚合成 "必须@ 4 / 不要求@ 2" 这样
 */
export function distributionOf (rows, pick, labelOf) {
  const counter = new Map();
  (rows || []).forEach(row => {
    const key = pick(row);
    counter.set(key, (counter.get(key) || 0) + 1);
  });
  return Array.from(counter.entries()).map(([key, count]) => ({
    key,
    count,
    label: labelOf(key)
  }));
}

/**
 * 明细面板顶部那句"组内配置不一致"的具体原因，没有混合时返回空数组
 */
export function mixedReasonsOf (rows) {
  const reasons = [];
  const types = distributionOf(rows, row => rowType(row), v => cqTypeLabel(v));
  if (types.length > 1) {
    reasons.push('类型 ' + types.map(o => `${o.label} ${o.count}`).join(' / '));
  }
  const scopes = distributionOf(rows, row => row.messageType || '', v => messageTypeLabel(v));
  if (scopes.length > 1) {
    reasons.push('范围 ' + scopes.map(o => `${o.label} ${o.count}`).join(' / '));
  }
  const atModes = distributionOf(rows, row => row.atBotMode || 'required', v => atBotShortLabel(v));
  if (atModes.length > 1) {
    reasons.push('@要求 ' + atModes.map(o => `${o.label} ${o.count}`).join(' / '));
  }
  const limited = (rows || []).filter(row => !!row.groupIds).length;
  const unlimited = (rows || []).length - limited;
  if (limited && unlimited) {
    reasons.push(`群号 ${limited} 条限定 / ${unlimited} 条不限`);
  }
  return reasons;
}

/**
 * 明细行右侧的触发范围摘要
 */
export function rowScopeText (row) {
  if (!row) {
    return '';
  }
  if (row.messageType === 'private') {
    return '仅私聊';
  }
  const ids = row.groupIds ? String(row.groupIds).split(',').filter(v => v.trim()).length : 0;
  const base = row.messageType === 'group' ? '仅群聊' : '群聊+私聊';
  return ids ? `${base} · ${ids}群` : base;
}

/**
 * 非文本回复的展示文案：本地文件显示文件名，外链显示地址
 */
export function rowFileLabel (row) {
  if (!row) {
    return '';
  }
  if (row.relativePath) {
    const name = String(row.relativePath).split(/[/\\]/).pop() || row.relativePath;
    return `本地 · ${name}`;
  }
  return row.url ? `网络 · ${row.url}` : '-';
}

/** 兜底类型选项（types 接口拿不到时用） */
export const FALLBACK_CQ_TYPES = CQ_TYPE_OPTIONS;
