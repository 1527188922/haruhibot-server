import { setToken, removeToken, getUsername } from '@/util/auth'
import { setStore, getStore } from '@/util/store'
import { encryption, deepClone } from '@/util/util'
import { loginByUsername, getUserInfo, getMenu, getTopMenu, logout, refreshToken } from '@/api/user'
import { formatPath } from '@/router/avue-router'
import website from "@/config/website";
import dynamic from "@/router/dynamic";
const user = {
  state: {
    userInfo: {},
    permission: {},
    roles: [],
    menuId: {},
    menu: getStore({ name: 'menu' }) || [],
    menuAll: getStore({ name: 'menuAll' }) || [],
    token: getStore({ name: 'token' }) || '',
    refreshToken: getStore({ name: 'refreshToken' }) || ''
  },
  actions: {
    //根据用户名登录
    LoginByUsername ({ commit }, userInfo = {}) {
      // const user = encryption({
      //   data: userInfo,
      //   type: 'Aes',
      //   key: 'avue',
      //   param: ['useranme', 'password']
      // });
      return new Promise((resolve,reject) => {
        loginByUsername(userInfo.username, userInfo.password, userInfo.code, userInfo.redomStr).then(({data:{code,message,data}}) => {
          if(code !== 200){
            reject({code,message,data})
            return
          }
          commit('SET_TOKEN', data);
          commit('SET_USERIFNO', data);
          // commit('SET_REFRESH_TOKEN', data)
          commit('DEL_ALL_TAG');
          resolve({code,message,data});
        })
      })
    },
    //根据手机号登录
    LoginByPhone ({ commit }, userInfo) {
      return new Promise((resolve) => {
        loginByUsername(userInfo.phone, userInfo.code).then(res => {
          const data = res.data.data;
          commit('SET_TOKEN', data);
          commit('DEL_ALL_TAG');
          resolve();
        })
      })
    },
    GetUserInfo ({ commit }) {
      return new Promise((resolve, reject) => {
        getUserInfo().then((res) => {
          const data = res.data.data;
          commit('SET_USERIFNO', data.userInfo);
          commit('SET_ROLES', data.roles);
          commit('SET_PERMISSION', data.permission)
          resolve(data);
        }).catch(err => {
          reject(err);
        })
      })
    },
    GetUserInfoInSession ({ commit }) {
      return new Promise((resolve, reject) => {
        let userInfo = null
        try {
          userInfo = JSON.parse(sessionStorage.getItem(website.userInfoKey))
        } catch (e) {
          userInfo = null
        }
        // sessionStorage 按标签页隔离，新开标签页/重开浏览器时可能不存在；
        // 用登录时写入 localStorage 的用户名兜底，仍取不到则视为登录态失效
        if (!userInfo || !userInfo.username) {
          const username = getUsername()
          if (!username) {
            reject(new Error('用户信息不存在'))
            return
          }
          userInfo = { username }
        }
        commit('SET_USERIFNO', userInfo);
        resolve(userInfo)
      })
    },
    //刷新token
    RefreshToken ({ state, commit }) {
      return new Promise((resolve, reject) => {
        refreshToken(state.refreshToken).then(res => {
          const data = res.data.data;
          commit('SET_TOKEN', data);
          commit('SET_REFRESH_TOKEN', data)
          resolve(data);
        }).catch(error => {
          reject(error)
        })
      })
    },
    // 登出
    LogOut ({ commit }) {
      return new Promise((resolve, reject) => {
        logout().then(() => {

        }).catch(error => {
          reject(error)
        }).finally(()=>{
          commit('SET_TOKEN', '')
          commit('SET_USERIFNO', {})
          commit('SET_REFRESH_TOKEN', '')
          commit('SET_MENUALL_NULL', [])
          commit('SET_MENU', [])
          commit('SET_ROLES', [])
          commit('DEL_ALL_TAG', [])
          removeToken()
          resolve()
        })
      })
    },
    //注销session
    FedLogOut ({ commit }) {
      return new Promise(resolve => {
        commit('SET_TOKEN', '')
        commit('SET_USERIFNO', {})
        commit('SET_REFRESH_TOKEN', '')
        commit('SET_MENUALL_NULL', [])
        commit('SET_MENU', [])
        commit('SET_ROLES', [])
        commit('DEL_ALL_TAG', [])
        removeToken()
        resolve()
      })
    },
    GetTopMenu () {
      return new Promise(resolve => {
        getTopMenu().then((res) => {
          const data = res.data.data || []
          resolve(data)
        })
      })
    },
    //获取系统菜单
    GetMenu ({ commit }, parentId) {
      return new Promise(resolve => {
        // TODO 从后端获取路由
        // getMenu(parentId).then((res) => {
        //   const data = res.data.data
        //   let menu = deepClone(data);
        //   menu.forEach(ele => formatPath(ele, true));
        //   commit('SET_MENUALL', menu)
        //   commit('SET_MENU', menu)
        //   resolve(menu)
        // })
        // TODO 前端写死路由
        const data = dynamic
        let menu = deepClone(data);
        menu.forEach(ele => formatPath(ele, true));
        commit('SET_MENUALL', menu)
        commit('SET_MENU', menu)
        resolve(menu)
      })
    },
  },
  mutations: {
    SET_TOKEN: (state, d) => {
      const token = d && d.token ? d.token : '';
      const username = d && d.username ? d.username : '';
      setToken(token, username)
      state.token = token;
      setStore({ name: 'token', content: token })
    },
    SET_REFRESH_TOKEN: (state, token) => {
      state.refreshToken = token;
      setStore({ name: 'refreshToken', content: state.token })
    },
    SET_MENUID (state, menuId) {
      state.menuId = menuId;
    },
    SET_USERIFNO: (state, userInfo) => {
      state.userInfo = userInfo || {};
      sessionStorage.setItem(website.userInfoKey, JSON.stringify(state.userInfo))
    },
    SET_MENUALL: (state, menuAll) => {
      let menu = state.menuAll;
      menuAll.forEach(ele => {
        let index = menu.findIndex(item => item.path === ele.path)
        if (index === -1) {
          menu.push(ele);
        } else {
          menu[index] = ele;
        }
      })
      state.menuAll = menu
      setStore({ name: 'menuAll', content: state.menuAll })
    },
    SET_MENUALL_NULL: (state) => {
      state.menuAll = []
      setStore({ name: 'menuAll', content: state.menuAll })
    },
    SET_MENU: (state, menu) => {
      state.menu = menu
      setStore({ name: 'menu', content: state.menu })
    },
    SET_ROLES: (state, roles) => {
      state.roles = roles;
    },
    SET_PERMISSION: (state, permission) => {
      state.permission = {};
      permission.forEach(ele => {
        state.permission[ele] = true;
      });
    }
  }

}
export default user