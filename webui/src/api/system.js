import request from '@/router/axios';
import { baseUrl } from '@/config/env';

/**
 *
 * @param action
 * @param data 对应接口的params字段
 * @param params {botId,async,echo,timeout}
 * @returns {AxiosPromise}
 */
export const botAction = (action,data,params) => request({
    url: `${baseUrl}/sys/bot/action/${action}`,
    method: 'post',
    params,
    data
})

export const restartBot = () => request({
    url: `${baseUrl}/sys/bot/restart`,
    method: 'post'
})

/**
 *
 * @param data{parentPath}
 * @param rootType 1=服务器根目录 2=bot程序根目录
 * @returns {AxiosPromise}
 */
export const findFileNodes = (data,rootType = '1') => request({
    url: `${baseUrl}/sys/file/nodes?rootType=${rootType}`,
    method: 'post',
    data
});

/**
 *
 * @param data{path:绝对路径}
 * @returns {AxiosPromise}
 */
export const readFileContent = (data) => request({
    url: baseUrl + '/sys/file/readContent',
    method: 'post',
    data
})


export const deleteFile = (data,rootType,password) => request({
    url: `${baseUrl}/sys/file/delete?rootType=${rootType}&password=${password}`,
    method: 'post',
    data
})

/**
 * 返回path
 * @param path
 * @returns {`${string}/sys/file/download?path=${string}`}
 */
export const downloadFileUrl = (path) =>  `${baseUrl}/sys/file/download?path=${path}`

export const saveFile = (data) => request({
    url: baseUrl + '/sys/file/save',
    method: 'post',
    data
})


export const botWsInfo = () => request({
    url: baseUrl + '/sys/botws/info',
    method: 'get'
})

/**
 * 当前ws连接中的机器人列表
 * @returns {AxiosPromise}
 */
export const botList = () => request({
    url: baseUrl + '/sys/bot/list',
    method: 'post'
})

export const botWsOperation = (command) => request({
    url: `${baseUrl}/sys/botws/opt?command=${command}`,
    method: 'post'
})

/**
 * 系统CPU、内存、磁盘占用及系统信息
 * @returns {AxiosPromise}
 */
export const systemUsage = () => request({
    url: baseUrl + '/sys/system/usage',
    method: 'get'
})

/**
 * 机器人上下线记录分页查询
 * @param data {selfId,subType,startTime,endTime,currentPage,pageSize}
 * @returns {AxiosPromise}
 */
export const searchBotOnlineRecord = (data) => request({
    url: baseUrl + '/sys/bot/online/search',
    method: 'post',
    data
})