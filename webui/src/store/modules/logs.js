import { recentErrorLogs } from '@/api/log'
const logs = {
  state: {
    logsList: [],
    logsTotal: 0,
  },
  actions: {
    //获取近24小时错误日志（最近10条 + 总数）
    FetchRecentErrorLogs ({ commit }) {
      return recentErrorLogs().then(({ data: { code, message, data } }) => {
        if (code !== 200) {
          return Promise.reject(new Error(message || '获取错误日志失败'))
        }
        commit('SET_LOGS', {
          logsList: (data && data.records) || [],
          logsTotal: (data && data.total) || 0
        })
      })
    },
  },
  mutations: {
    SET_LOGS: (state, { logsList, logsTotal }) => {
      state.logsList = logsList
      state.logsTotal = logsTotal
    }
  }

};

export default logs;
