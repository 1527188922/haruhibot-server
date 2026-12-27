import {
  setStore,
  getStore
} from '@/util/store'
import website from '@/config/website'
const common = {
  state: {
    language: getStore({ name: 'language' }) || 'zh',
    isCollapse: false,
    isFullScren: false,
    isMenu: true,
    isRefresh: true,
    screen: -1,
    // 视口尺寸：只随断点变化刷新，供移动端布局/像素计算使用
    screenWidth: 0,
    screenHeight: 0,
    setting: website.setting
  },
  mutations: {
    SET_LANGUAGE: (state, language) => {
      state.language = language
      setStore({
        name: 'language',
        content: state.language
      })
    },
    SET_COLLAPSE: (state) => {
      state.isCollapse = !state.isCollapse;
    },
    SET_IS_MENU: (state, menu) => {
      state.isMenu = menu;
    },
    SET_IS_REFRESH: (state, refresh) => {
      state.isRefresh = refresh;
    },
    SET_FULLSCREN: (state) => {
      state.isFullScren = !state.isFullScren;
    },
    SET_SCREEN: (state, screen) => {
      if (typeof screen === 'object' && screen !== null) {
        state.screen = screen.screen;
        state.screenWidth = screen.width;
        state.screenHeight = screen.height;
        return;
      }
      state.screen = screen;
    },
  }
}
export default common
