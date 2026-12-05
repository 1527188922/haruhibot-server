<template>
  <div id="SystemLogList">
    <basic-container>
      <el-row>
        <query-form :model="queryFormObj" inline ref="queryForm" size="small">
          <el-form-item prop="level">
            <el-select v-model="queryFormObj.level" class="form-input" clearable placeholder="日志级别">
              <el-option v-for="item in levelList" :key="item" :value="item" :label="item"></el-option>
            </el-select>
          </el-form-item>
          <el-form-item prop="businessModule">
            <el-select v-model="queryFormObj.businessModule" class="form-input" clearable filterable placeholder="业务模块">
              <el-option v-for="item in businessModuleList" :key="item.code" :value="item.name" :label="item.name">
                <span>{{ item.name }}（{{ item.code }}）</span>
              </el-option>
            </el-select>
          </el-form-item>
          <el-form-item prop="groupId">
            <group-select v-model="queryFormObj.groupId" width="180px" placeholder="输入群号或群名" :limit="-1"/>
          </el-form-item>
          <el-form-item prop="userId">
            <el-input placeholder="QQ" v-model="queryFormObj.userId" class="form-input" maxlength="20" clearable></el-input>
          </el-form-item>
          <el-form-item prop="traceId">
            <el-input placeholder="TraceId" v-model="queryFormObj.traceId" class="form-input" maxlength="100" clearable></el-input>
          </el-form-item>
          <el-form-item prop="message">
            <el-input placeholder="日志内容" v-model="queryFormObj.message" class="form-input" maxlength="500" clearable></el-input>
          </el-form-item>
          <el-form-item prop="throwable">
            <el-input placeholder="异常内容" v-model="queryFormObj.throwable" class="form-input" maxlength="500" clearable></el-input>
          </el-form-item>
          <el-form-item prop="loggerName">
            <el-input placeholder="记录器" v-model="queryFormObj.loggerName" class="form-input" maxlength="200" clearable></el-input>
          </el-form-item>
          <el-form-item prop="requestUri">
            <el-input placeholder="请求地址" v-model="queryFormObj.requestUri" class="form-input" maxlength="500" clearable></el-input>
          </el-form-item>
          <el-form-item prop="userName">
            <el-input placeholder="用户名" v-model="queryFormObj.userName" class="form-input" maxlength="100" clearable></el-input>
          </el-form-item>
          <el-form-item prop="datetimerange">
            <el-date-picker popper-class="responsive-date-range"
                class="form-date-picker"
                v-model="queryFormObj.datetimerange"
                type="datetimerange"
                value-format="yyyy-MM-dd HH:mm:ss"
                :default-time="['00:00:00', '23:59:59']"
                :picker-options="pickerOptions"
                range-separator="-"
                start-placeholder="记录开始时间"
                end-placeholder="记录结束时间"
                align="right">
            </el-date-picker>
          </el-form-item>
        </query-form>
      </el-row>
      <el-row class="query-form-option-buts">
        <el-button type="primary" size="small" @click="search" plain icon="el-icon-search">查询</el-button>
        <el-button type="primary" size="small" @click="resetQueryForm" plain icon="el-icon-refresh-right">重置</el-button>
      </el-row>
    </basic-container>

    <basic-container>
      <mobile-record-list v-if="isMobileView" :rows="tableData" :loading="tableLoading"
          title-field="businessModule" fallback-field="level" avatar-field="userAvatarUrl"
          :fields="[{label:'记录时间',format:row=>this.formatLogTime(row.createTime)},{label:'业务模块',prop:'businessModule'},{label:'线程',prop:'threadName'},{label:'群号',prop:'groupId'},{label:'QQ',prop:'userId'},{label:'用户',prop:'userName'}]"
          :detail-fields="[{label:'TraceId',prop:'traceId'},{label:'请求',format:formatRequest},{label:'客户端IP',prop:'clientIp'},{label:'记录器',format:row=>this.simplifyClassName(row.loggerName)},{label:'类方法',format:formatClassMethod},{label:'处理器',format:formatHandler}]">
        <template #header="{row}"><el-tag :type="levelTagType(row.level)">{{row.level}}</el-tag></template>
        <template #summary="{row}"><div class="log-message-cell">{{row.message}}</div></template>
        <template #actions="{row}">
          <el-button size="small" @click="showDetail('日志内容', row.message)">完整日志</el-button>
          <el-button v-if="row.throwable" size="small" @click="showDetail('异常堆栈', row.throwable)">异常堆栈</el-button>
          <el-button v-if="row.rawMsg" size="small" @click="showRawMessage(row)">原始上报</el-button>
        </template>
      </mobile-record-list>
      <el-table v-show="!isMobileView" tooltip-effect="light" :data="tableData" v-loading="tableLoading" border
                stripe max-height="800" size="small" ref="dataTable" highlight-current-row>
        <el-table-column :fixed="!isMobileView" label="序号" width="45" align="center">
          <template slot-scope="scope">{{ scope.$index + 1 }}</template>
        </el-table-column>
        <el-table-column :fixed="!isMobileView" label="级别 / 记录时间 / 业务模块 / 线程" width="320">
          <template slot-scope="{row}">
            <div class="log-meta-cell">
              <div class="log-meta-cell__row">
                <el-tag size="mini" :type="levelTagType(row.level)" effect="plain">{{ row.level }}</el-tag>
                <span class="log-meta-cell__time">{{ formatLogTime(row.createTime) }}</span>
              </div>
              <div class="log-meta-cell__row log-meta-cell__sub">
                <span class="log-meta-cell__module" :title="row.businessModule">{{ row.businessModule || '-' }}</span>
                <span class="log-meta-cell__thread" :title="row.threadName">{{ row.threadName || '-' }}</span>
              </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="群号" min-width="150" align="center">
          <template slot-scope="{row}">
            <multi-cell v-if="row.groupId" :image-url="row.groupAvatarUrl" :text-list="[String(row.groupId)]"/>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="QQ" min-width="150" align="center">
          <template slot-scope="{row}">
            <multi-cell v-if="row.userId" :image-url="row.userAvatarUrl" :text-list="[String(row.userId)]"/>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="日志内容" prop="message" min-width="420">
          <template slot-scope="{row}">
            <div class="log-message-cell" @click="showDetail('日志内容', row.message)">
              {{ row.message }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="异常" prop="throwable" min-width="120" align="center">
          <template slot-scope="{row}">
            <el-button v-if="row.throwable" type="text" size="small" @click="showDetail('异常堆栈', row.throwable)">查看</el-button>
          </template>
        </el-table-column>
        <el-table-column label="原始上报" min-width="100" align="center">
          <template slot-scope="{row}">
            <el-button v-if="row.rawMsg" type="text" size="small" @click="showRawMessage(row)">查看</el-button>
          </template>
        </el-table-column>
        <el-table-column label="TraceId" prop="traceId" min-width="180" show-tooltip-when-overflow/>
        <el-table-column label="请求" min-width="220" show-tooltip-when-overflow>
          <template slot-scope="{row}">
            <span>{{ formatRequest(row) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="用户" prop="userName" min-width="100" align="center" show-tooltip-when-overflow/>
        <el-table-column label="客户端IP" prop="clientIp" min-width="120" align="center" show-tooltip-when-overflow/>
        <el-table-column label="记录器 / 类方法 / 处理器" min-width="300">
          <template slot-scope="{row}">
            <div class="log-source-cell">
              <div v-if="row.loggerName" class="log-source-cell__line" :title="row.loggerName">
                <span class="log-source-cell__label">记录器</span>{{ simplifyClassName(row.loggerName) }}
              </div>
              <div v-if="formatClassMethod(row)" class="log-source-cell__line" :title="fullClassMethod(row)">
                <span class="log-source-cell__label">类方法</span>{{ formatClassMethod(row) }}
              </div>
              <div v-if="formatHandler(row)" class="log-source-cell__line" :title="fullHandler(row)">
                <span class="log-source-cell__label">处理器</span>{{ formatHandler(row) }}
              </div>
              <span v-if="!row.loggerName && !formatClassMethod(row) && !formatHandler(row)">-</span>
            </div>
          </template>
        </el-table-column>
      </el-table>
      <div class="pagination-box">
        <el-pagination v-bind="responsivePagination(pagination)" @size-change="sizeChange" @current-change="currentChange" />
      </div>
    </basic-container>
    <raw-message-dialog ref="rawMessageDialog"></raw-message-dialog>
  </div>
</template>

<script>
import {enumList, searchSystemLog} from "@/api/log";
import MultiCell from "@/components/multi-cell.vue";
import GroupSelect from "@/components/select/group-select.vue";
import RawMessageDialog from "@/components/dialog/raw-message-dialog.vue";
import {formatDateTimeWithDaysAgo} from "@/util/date";

function buildRecentRange(offset) {
  const end = new Date();
  const start = new Date(end.getTime() - offset);
  return [start, end];
}

export default {
  name: 'SystemLogList',
  components: {MultiCell, GroupSelect, RawMessageDialog},
  data() {
    return {
      tableLoading: false,
      levelList: ['ERROR', 'WARN', 'INFO', 'DEBUG', 'TRACE'],
      businessModuleList: [],
      queryFormObj: {
        traceId: '',
        businessModule: '',
        groupId: '',
        userId: '',
        level: '',
        loggerName: '',
        message: '',
        throwable: '',
        requestUri: '',
        userName: '',
        datetimerange: []
      },
      pickerOptions: {
        shortcuts: [{
          text: '近5分钟',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(5 * 60 * 1000));
          }
        }, {
          text: '近10分钟',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(10 * 60 * 1000));
          }
        }, {
          text: '近30分钟',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(30 * 60 * 1000));
          }
        }, {
          text: '近1小时',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(60 * 60 * 1000));
          }
        }, {
          text: '近2小时',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(2 * 60 * 60 * 1000));
          }
        }, {
          text: '今天',
          onClick(picker) {
            const end = new Date();
            end.setHours(23, 59, 59);
            const start = new Date();
            start.setHours(0, 0, 0);
            picker.$emit('pick', [start, end]);
          }
        }, {
          text: '近一周',
          onClick(picker) {
            const end = new Date();
            const start = new Date();
            start.setTime(start.getTime() - 3600 * 1000 * 24 * 7);
            picker.$emit('pick', [start, end]);
          }
        }, {
          text: '近一个月',
          onClick(picker) {
            const end = new Date();
            const start = new Date();
            start.setTime(start.getTime() - 3600 * 1000 * 24 * 30);
            picker.$emit('pick', [start, end]);
          }
        }]
      },
      tableData: [],
      pagination: {
        currentPage: 1,
        pageSizes: [10, 30, 50, 100, 500],
        pageSize: 30,
        layout: 'total, sizes, prev, pager, next, jumper',
        background: true,
        total: 0
      }
    }
  },
  mounted() {
    this.selectBusinessModuleList()
    this.search()
  },
  methods: {
    selectBusinessModuleList() {
      enumList('BusinessModuleEnum').then(({data: {code, message, data}}) => {
        if (code !== 200) {
          return this.$message.error(message)
        }
        this.businessModuleList = data || []
      })
    },
    search() {
      this.pagination.currentPage = 1
      this.selectTableData()
    },
    resetQueryForm() {
      this.$refs.queryForm.resetFields()
    },
    sizeChange(v) {
      this.pagination.pageSize = v
      this.selectTableData()
    },
    currentChange(v) {
      this.pagination.currentPage = v
      this.selectTableData()
    },
    selectTableData() {
      this.tableLoading = true
      // 群号/QQ为空时传null，避免空字符串被后端当作数字解析
      const params = {...this.queryFormObj}
      params.groupId = params.groupId === '' ? null : params.groupId
      params.userId = params.userId === '' ? null : params.userId
      searchSystemLog({
        ...params,
        currentPage: this.pagination.currentPage,
        pageSize: this.pagination.pageSize
      }).then(({data: {code, message, data}}) => {
        if (code !== 200) {
          return this.$message.error(message)
        }
        this.tableData = data.records || []
        this.pagination.total = data.total
      }).finally(() => {
        this.tableLoading = false
      })
    },
    levelTagType(level) {
      const typeMap = {
        ERROR: 'danger',
        WARN: 'warning',
        INFO: 'success',
        DEBUG: 'info',
        TRACE: ''
      }
      return typeMap[level] || ''
    },
    showDetail(title, content) {
      this.$alert(`<pre class="system-log-detail">${this.escapeHtml(content || '')}</pre>`, title, {
        dangerouslyUseHTMLString: true,
        customClass: 'system-log-detail-alert',
        confirmButtonText: '关闭'
      })
    },
    showRawMessage(row) {
      this.$refs.rawMessageDialog.open(row && row.rawMsg, '原始上报')
    },
    escapeHtml(text) {
      return text
          .replace(/&/g, '&amp;')
          .replace(/</g, '&lt;')
          .replace(/>/g, '&gt;')
          .replace(/"/g, '&quot;')
          .replace(/'/g, '&#39;')
    },
    /** 记录时间：yyyy-MM-dd HH:mm:ss.SSS（今天/昨天/X天前） */
    formatLogTime(value) {
      return formatDateTimeWithDaysAgo(value, true)
    },
    /** 全限定类名只保留最后一段：com.foo.BilibiliService -> BilibiliService */
    simplifyClassName(name) {
      if (!name) {
        return ''
      }
      const text = String(name)
      const index = text.lastIndexOf('.')
      return index === -1 ? text : text.slice(index + 1)
    },
    formatRequest(row) {
      const method = row.requestMethod ? `[${row.requestMethod}] ` : ''
      const uri = row.requestUri || ''
      const query = row.queryString ? `?${row.queryString}` : ''
      return `${method}${uri}${query}`
    },
    fullClassMethod(row) {
      if (!row.className && !row.methodName) {
        return ''
      }
      return `${row.className || ''}${row.methodName ? '#' + row.methodName : ''}`
    },
    formatClassMethod(row) {
      const className = this.simplifyClassName(row.className)
      if (!className && !row.methodName) {
        return ''
      }
      return `${className}${row.methodName ? '#' + row.methodName : ''}`
    },
    fullHandler(row) {
      if (!row.handlerClass && !row.handlerMethod) {
        return ''
      }
      return `${row.handlerClass || ''}${row.handlerMethod ? '#' + row.handlerMethod : ''}`
    },
    formatHandler(row) {
      const handlerClass = this.simplifyClassName(row.handlerClass)
      if (!handlerClass && !row.handlerMethod) {
        return ''
      }
      return `${handlerClass}${row.handlerMethod ? '#' + row.handlerMethod : ''}`
    }
  }
}
</script>

<style lang="scss" scoped>
#SystemLogList {
  .form-date-picker {
    width: 372px;
    max-width: 100%;
  }

  .enum-code {
    float: right;
    color: #8492a6;
    font-size: 12px;
  }

  .log-message-cell {
    display: -webkit-box;
    max-height: 66px;
    overflow: hidden;
    line-height: 22px;
    word-break: break-all;
    white-space: normal;
    cursor: pointer;
    -webkit-line-clamp: 3;
    -webkit-box-orient: vertical;
  }

  // 级别/记录时间/业务模块/线程 合并单元格
  .log-meta-cell {
    line-height: 18px;
    text-align: left;

    &__row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 6px;
    }

    &__time {
      font-size: 12px;
      color: #606266;
    }

    &__sub {
      margin-top: 2px;
      font-size: 12px;
      color: #909399;
    }

    &__module,
    &__thread {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      min-width: 0;
    }

    &__module {
      flex: 0 1 auto;
      max-width: 45%;
    }

    &__thread {
      flex: 1;
    }
  }

  // 记录器/类方法/处理器 合并单元格
  .log-source-cell {
    font-size: 12px;
    line-height: 18px;
    color: #606266;
    text-align: left;

    &__line {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    &__label {
      display: inline-block;
      width: 42px;
      margin-right: 4px;
      color: #a8abb2;
    }
  }
}
</style>

<style lang="scss">
.system-log-detail-alert {
  width: 70vw;
  max-width: 1000px;

  .system-log-detail {
    max-height: 60vh;
    overflow: auto;
    white-space: pre-wrap;
    word-break: break-all;
    line-height: 1.5;
    font-family: Consolas, Monaco, 'Courier New', monospace;
  }
}
</style>
