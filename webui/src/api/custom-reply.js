import request from '@/router/axios';
import { baseUrl } from '@/config/env';

export const search = (data) => request({
    url: baseUrl + '/customReply/search',
    method: 'post',
    timeout: 60 * 1000,
    data
});

/**
 * 新增/修改都是 multipart 表单：data 传 FormData，文件是其中名为 file 的一个字段。
 * 不要手动设置 Content-Type，交给浏览器自带 boundary。
 * 超时放宽到 5 分钟：视频上传在机械盘/弱网下 60 秒不够。
 */
export const add = (data) => request({
    url: baseUrl + '/customReply/add',
    method: 'post',
    timeout: 5 * 60 * 1000,
    data
});

export const update = (data) => request({
    url: baseUrl + '/customReply/update',
    method: 'post',
    timeout: 5 * 60 * 1000,
    data
});

export const deleteBatch = (data) => request({
    url: baseUrl + '/customReply/deleteBatch',
    method: 'post',
    timeout: 60 * 1000,
    data
});

/**
 * 启用/禁用：{id, deleted}，deleted=0 启用、1 禁用。
 * 字段名沿用库里的 deleted，实际作用是状态开关：禁用只是不参与匹配，记录仍在列表里；
 * 要真删走 deleteBatch。
 */
export const updateStatus = (data) => request({
    url: baseUrl + '/customReply/updateStatus',
    method: 'post',
    timeout: 60 * 1000,
    data
});

export const refresh = () => request({
    url: baseUrl + '/customReply/refresh',
    method: 'post',
    timeout: 60 * 1000
});

/**
 * 清理没有被任何记录引用的文件（换文件/删记录不会自动删盘，由这里统一回收）
 */
export const cleanupFiles = () => request({
    url: baseUrl + '/customReply/files/cleanup',
    method: 'post',
    timeout: 5 * 60 * 1000
});

let uploadTypesPromise = null;

/**
 * 可上传的消息类型与允许的扩展名（后端唯一声明处），进程内缓存一次。
 * 注意：体积上限后端不下发，超了由容器拒绝并返回中文提示，前端不做体积校验。
 * 拉取失败返回空数组，调用方降级为本地兜底列表、不做格式校验。
 */
export const loadUploadTypes = () => {
    if (!uploadTypesPromise) {
        uploadTypesPromise = request({
            url: baseUrl + '/customReply/types',
            method: 'post',
            timeout: 10 * 1000
        }).then(({data}) => (data && data.code === 200 ? (data.data || []) : []))
            .catch(() => {
                // 失败不缓存，下次进弹窗再试
                uploadTypesPromise = null;
                return [];
            });
    }
    return uploadTypesPromise;
};
