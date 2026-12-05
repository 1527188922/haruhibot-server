/**
 * 时间展示工具
 *
 * 后端时间格式不统一：系统日志是 yyyyMMddHHmmssSSS，其他接口可能是时间戳或 yyyy-MM-dd HH:mm:ss。
 * 这里统一解析并输出列表展示需要的格式，避免各页面各写一份。
 */

const DAY_MILLIS = 24 * 60 * 60 * 1000;

function pad(value, length = 2) {
  return String(value).padStart(length, '0');
}

function startOfDay(date) {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();
}

/**
 * 解析后端时间，无法解析返回 null
 * 支持：Date、时间戳（秒/毫秒）、yyyyMMddHHmmss[SSS]、yyyy-MM-dd HH:mm:ss[.SSS]
 */
export function parseDateTime(value) {
  if (value === null || value === undefined || value === '') {
    return null;
  }
  if (value instanceof Date) {
    return Number.isNaN(value.getTime()) ? null : value;
  }
  if (typeof value === 'number') {
    const date = new Date(value < 1e12 ? value * 1000 : value);
    return Number.isNaN(date.getTime()) ? null : date;
  }

  const text = String(value).trim();
  if (!text) {
    return null;
  }

  // yyyyMMddHHmmss / yyyyMMddHHmmssSSS
  const compact = /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})(\d{1,3})?$/.exec(text);
  if (compact) {
    const date = new Date(
        Number(compact[1]),
        Number(compact[2]) - 1,
        Number(compact[3]),
        Number(compact[4]),
        Number(compact[5]),
        Number(compact[6]),
        Number((compact[7] || '0').padEnd(3, '0'))
    );
    return Number.isNaN(date.getTime()) ? null : date;
  }

  // 纯数字时间戳
  if (/^\d+$/.test(text)) {
    const num = Number(text);
    if (!Number.isFinite(num)) {
      return null;
    }
    const date = new Date(text.length <= 10 ? num * 1000 : num);
    return Number.isNaN(date.getTime()) ? null : date;
  }

  // yyyy-MM-dd HH:mm:ss[.SSS]
  const dashed = /^(\d{4})-(\d{1,2})-(\d{1,2})(?:[ T](\d{1,2}):(\d{1,2})(?::(\d{1,2}))?(?:\.(\d{1,3}))?)?$/.exec(text);
  if (dashed) {
    const date = new Date(
        Number(dashed[1]),
        Number(dashed[2]) - 1,
        Number(dashed[3]),
        Number(dashed[4] || 0),
        Number(dashed[5] || 0),
        Number(dashed[6] || 0),
        Number((dashed[7] || '0').padEnd(3, '0'))
    );
    return Number.isNaN(date.getTime()) ? null : date;
  }

  const date = new Date(text);
  return Number.isNaN(date.getTime()) ? null : date;
}

/**
 * 格式化为 yyyy-MM-dd HH:mm:ss[.SSS]，无法解析返回空串
 */
export function formatDateTime(value, showMillis = false) {
  const date = parseDateTime(value);
  if (!date) {
    return '';
  }
  const millis = showMillis ? '.' + pad(date.getMilliseconds(), 3) : '';
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} `
      + `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}${millis}`;
}

/**
 * 相对天数文案：今天 / 昨天 / X天前，无法解析返回空串
 */
export function formatDaysAgo(value) {
  const date = parseDateTime(value);
  if (!date) {
    return '';
  }
  const days = Math.round((startOfDay(new Date()) - startOfDay(date)) / DAY_MILLIS);
  if (days <= 0) {
    return '今天';
  }
  if (days === 1) {
    return '昨天';
  }
  return `${days}天前`;
}

/**
 * 列表展示：yyyy-MM-dd HH:mm:ss.SSS（今天/昨天/X天前）
 */
export function formatDateTimeWithDaysAgo(value, showMillis = true) {
  const text = formatDateTime(value, showMillis);
  if (!text) {
    return '';
  }
  return `${text}（${formatDaysAgo(value)}）`;
}
