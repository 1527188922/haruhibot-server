function randomColor () {
    return '#' + Math.random().toString(16).substr(2, 6).toUpperCase();
}

// const demo = [
//     {
//         label: "缓冲",
//         path: '/cache',
//         component: 'views/util/cache',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'cache',
//             keepAlive: true
//         },
//         children: []
//     }, {
//         label: "参数",
//         path: '/params',
//         component: 'views/util/params',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'params',
//         },
//     }, {
//         label: "详情页",
//         path: '/detail',
//         component: 'views/util/detail',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'detail',
//         }
//     }, {
//         label: "标签",
//         path: '/tags',
//         component: 'views/util/tags',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'tags',
//         },
//         children: []
//     }, {
//         label: "存储",
//         path: '/store',
//         component: 'views/util/store',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'store',
//         },
//         children: []
//     }, {
//         label: "日志监控",
//         path: '/logs',
//         component: 'views/util/logs',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'logs',
//         },
//         children: []
//     }, {
//         label: "通用模板",
//         path: '/crud',
//         component: 'views/util/crud',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'crud',
//         },
//         children: []
//     }, {
//         label: "表格",
//         path: '/table',
//         component: 'views/util/table',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'table',
//         },
//         children: []
//     }, {
//         label: "表单",
//         path: '/form',
//         component: 'views/util/form',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'form'
//         },
//         children: []
//     }, {
//         label: "权限",
//         path: '/permission',
//         component: 'views/util/permission',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'permission',
//         },
//         children: []
//     }, {
//         label: "表格表单",
//         path: '/crud-form',
//         component: 'views/util/crud-form',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'crudForm',
//         },
//         children: []
//     }, {
//         label: "返回顶部",
//         path: '/top',
//         component: 'views/util/top',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'top',
//         },
//         children: []
//     }, {
//         label: "图钉",
//         path: '/affix',
//         component: 'views/util/affix',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'affix',
//         },
//         children: []
//     }, {
//         label: '多级菜单',
//         path: '/deep',
//         iconBgColor: randomColor(),
//         children: [{
//             label: '多级菜单1-1',
//             path: 'deep',
//             iconBgColor: randomColor(),
//             children: [{
//                 label: '多级菜单2-1',
//                 path: 'deep',
//                 iconBgColor: randomColor(),
//                 component: 'views/util/deep',
//             }]
//         }]
//     }, {
//         label: "外部页面",
//         path: '/out',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'out',
//         },
//         children: [{
//             label: "官方网站(内嵌页面)",
//             path: 'website',
//             href: 'https://avuejs.com',
//             icon: 'icon-caidan',
//             iconBgColor: randomColor(),
//             meta: {
//                 i18n: 'website',
//             }
//         }, {
//             label: "全局函数(外链页面)",
//             path: 'api',
//             href: 'https://avuejs.com/docs/api?test1=1&test2=2',
//             icon: 'icon-caidan',
//             iconBgColor: randomColor(),
//             meta: {
//                 target: '_blank',
//                 i18n: 'api',
//             }
//         }]
//     }, {
//         label: "异常页",
//         path: '/error',
//         meta: {
//             i18n: 'error',
//         },
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         children: [{
//             label: "error403",
//             path: 'error',
//             component: 'components/error-page/403',
//             icon: 'icon-caidan',
//             iconBgColor: randomColor(),
//             children: []
//         }, {
//             label: "error404",
//             path: '404',
//             component: 'components/error-page/404',
//             icon: 'icon-caidan',
//             iconBgColor: randomColor(),
//             children: []
//         }, {
//             label: "error500",
//             path: '500',
//             component: 'components/error-page/500',
//             icon: 'icon-caidan',
//             iconBgColor: randomColor(),
//             children: []
//         }]
//     }, {
//         label: "关于",
//         path: '/about',
//         component: 'views/util/about',
//         icon: 'icon-caidan',
//         iconBgColor: randomColor(),
//         meta: {
//             i18n: 'about',
//         },
//         children: []
//     }
// ]

const release = [{
    label: "聊天记录",
    path: '/chat-record',
    component: 'views/chat-record/index',
    icon: 'el-icon-chat-dot-round',
    iconBgColor: randomColor(),
    meta: {
        i18n: 'chat-record',
        keepAlive: true
    },
    children: []
},{
    label: "好友列表",
    path: '/friend-list',
    component: 'views/friend-list/index',
    icon: 'el-icon-user',
    iconBgColor: randomColor(),
    meta: {
        // i18n: 'friend-list',
        keepAlive: true
    },
    children: []
},{
    label: "群聊查询",
    path: '/group-list',
    component: 'views/group-list/index',
    icon: 'el-icon-s-custom',
    iconBgColor: randomColor(),
    meta: {
        // i18n: 'group-list',
        keepAlive: true
    },
    children: []
},{
    label: "群词条",
    path: '/word-strip',
    component: 'views/word-strip/index',
    icon: 'el-icon-collection-tag',
    iconBgColor: randomColor(),
    meta: {
        // i18n: 'word-strip',
        keepAlive: true
    },
    children: []
},{
    label: "自定义回复",
    path: '/custom-reply',
    // 新管理页：左列正则、右侧该正则下的回复；老页面 views/custom-reply 保留未删，回滚时改回这里即可
    component: 'views/custom-reply-group/index',
    icon: 'el-icon-chat-line-square',
    iconBgColor: randomColor(),
    meta: {
        keepAlive: true
    },
    children: []
},{
    label: "字典数据",
    path: '/dict',
    component: 'views/dict-list/index',
    icon: 'el-icon-notebook-2',
    iconBgColor: randomColor(),
    meta: {
        // i18n: 'dict',
        keepAlive: true
    },
    children: []
},{
    label: "JM漫画",
    path: '/jmcomic',
    component: 'views/jmcomic/index',
    icon: 'el-icon-picture',
    iconBgColor: randomColor(),
    meta: {
        keepAlive: true
    },
    children: []
}, {
    label: "BILIBILI订阅",
    path: '/bilibili-subscribe',
    component: 'views/bilibili-subscribe/index',
    icon: 'el-icon-bell',
    iconBgColor: randomColor(),
    meta: {
        // i18n: 'bilibili-subscribe',
        keepAlive: true
    },
    children: []
}, {
    label: "BILIBILI视频",
    path: '/bilibili-video',
    component: 'views/bilibili-video/index',
    icon: 'el-icon-video-play',
    iconBgColor: randomColor(),
    meta: {
        // i18n: 'bilibili-video',
        keepAlive: true
    },
    children: []
}, {
    label: 'AI 聊天',
    path: '/ai',
    icon: 'el-icon-chat-dot-round',
    iconBgColor: randomColor(),
    children: [{
        label: 'AI 概览',
        path: '/ai/overview',
        icon: 'el-icon-data-analysis',
        iconBgColor: randomColor(),
        component: 'views/ai/overview/index',
        meta: {
            keepAlive: true
        },
        children: []
    }, {
        label: '会话管理',
        path: '/ai/session',
        icon: 'el-icon-chat-line-round',
        iconBgColor: randomColor(),
        component: 'views/ai/session/index',
        meta: {
            keepAlive: true
        },
        children: []
    }, {
        label: '角色卡',
        path: '/ai/role',
        icon: 'el-icon-user',
        iconBgColor: randomColor(),
        component: 'views/ai/role/index',
        meta: {
            keepAlive: true
        },
        children: []
    }, {
        label: '提示词预览',
        path: '/ai/prompt',
        icon: 'el-icon-magic-stick',
        iconBgColor: randomColor(),
        component: 'views/ai/prompt/index',
        meta: {
            keepAlive: true
        },
        children: []
    }]
}, {
    label: '系统管理',
    path: '/system',
    icon: 'el-icon-setting',
    iconBgColor: randomColor(),
    children: [{
        label: '配置管理',
        path: '/config',
        icon: 'el-icon-s-tools',
        iconBgColor: randomColor(),
        component: 'views/config/index',
        meta: {
            keepAlive: true
        },
        children: []
    }, {
        label: '服务器文件',
        path: '/file',
        icon: 'el-icon-folder-opened',
        iconBgColor: randomColor(),
        component: 'views/system/file/index',
        children: []
    }, {
            label: '数据库管理',
            path: '/database-manage',
            icon: 'el-icon-coin',
            iconBgColor: randomColor(),
            component: 'views/system/database-manage/index',
            children: []
    }, {
        label: '系统日志',
        path: '/logs',
        icon: 'el-icon-document',
        iconBgColor: randomColor(),
        component: 'views/system/log-list/index',
        children: []
    }, {
        label: '连接记录',
        path: '/bot-online-record',
        icon: 'el-icon-connection',
        iconBgColor: randomColor(),
        component: 'views/system/bot-online-record/index',
        meta: {
            keepAlive: true
        },
        children: []
    }, {
        label: '日志监控',
        path: '/log-monitor',
        icon: 'el-icon-monitor',
        iconBgColor: randomColor(),
        component: 'views/system/log-monitor/index',
        children: []
    }]
}

    ,{
        label: "外部页面",
        path: '/out',
        icon: 'el-icon-link',
        iconBgColor: randomColor(),
        meta: {
            i18n: 'out',
        },
        children: [{
            label: "go-cqhttp",
            path: 'go-cqhttp',
            href: 'https://docs.go-cqhttp.org',
            icon: 'el-icon-link',
            iconBgColor: randomColor(),
            meta: {
                target: '_blank',
                // i18n: 'api',
            }
        },{
            label: "NapCat",
            path: 'nap-cat',
            href: 'https://napneko.github.io',
            icon: 'el-icon-link',
            iconBgColor: randomColor(),
            meta: {
                target: '_blank',
                // i18n: 'api',
            }
        }]

    }]

// export default [...release,...demo]
export default [...release]
