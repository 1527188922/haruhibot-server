import request from '@/router/axios';
import { baseUrl } from '@/config/env';

/**
 * 新管理页（按正则分组）的接口。
 *
 * 单条回复的新增/修改/删除/启停与老页面完全一样，直接复用 @/api/custom-reply，
 * 这里只放"以正则为单位"的四个新接口 + 统计。
 */
export {
    add,
    update,
    deleteBatch,
    updateStatus,
    refresh,
    cleanupFiles,
    loadUploadTypes
} from './custom-reply';

/**
 * 顶部统计：正则数 / 回复数 / 启用数 / 全启用组数 / 全禁用组数 / 混合组数
 */
export const stats = () => request({
    url: baseUrl + '/customReply/stats',
    method: 'post',
    timeout: 60 * 1000
});

/**
 * 按正则分页查询：返回的 total 是正则数（不是回复条数）。
 * 筛选是组级语义：组内任意一条命中就返回整组，但 replyCount 仍是整组真实条数。
 */
export const groupSearch = (data) => request({
    url: baseUrl + '/customReply/groupSearch',
    method: 'post',
    timeout: 60 * 1000,
    data
});

/**
 * 某个正则下的全部回复（含禁用），一次最多 500 条，超出时 truncated=true
 */
export const groupDetail = (data) => request({
    url: baseUrl + '/customReply/groupDetail',
    method: 'post',
    timeout: 60 * 1000,
    data
});

/**
 * 整组修改：{regexList, messageType?, atBotMode?, deleted?, groupIds?}
 * groupIds 省略=不修改、"all"=清空成不限群、其余是逗号分隔的群号。
 * 只认这四项，reply / cqType / 文件传了也不会生效（后端请求模型里没有）。
 */
export const batchUpdate = (data) => request({
    url: baseUrl + '/customReply/batchUpdate',
    method: 'post',
    timeout: 5 * 60 * 1000,
    data
});

/**
 * 删除整组：请求体是正则数组 ["^a$","^b$"]
 */
export const deleteGroups = (data) => request({
    url: baseUrl + '/customReply/deleteGroups',
    method: 'post',
    timeout: 5 * 60 * 1000,
    data
});
