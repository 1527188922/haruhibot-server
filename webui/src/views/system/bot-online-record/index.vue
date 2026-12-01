<template>
  <div id="BotOnlineRecord">
    <basic-container>
      <el-row>
        <query-form :model="queryFormObj" inline ref="queryForm" size="small">
          <el-form-item prop="selfId">
            <el-input placeholder="QQ号" v-model="queryFormObj.selfId" class="form-input" maxlength="20" clearable></el-input>
          </el-form-item>
          <el-form-item prop="subType">
            <el-select v-model="queryFormObj.subType" class="form-input" clearable placeholder="事件类型">
              <el-option v-for="item in subTypeList" :key="item.value" :value="item.value" :label="item.label"></el-option>
            </el-select>
          </el-form-item>
          <el-form-item prop="datetimerange">
            <el-date-picker popper-class="responsive-date-range"
                class="form-date-picker"
                v-model="queryFormObj.datetimerange"
                type="datetimerange"
                value-format="timestamp"
                :default-time="['00:00:00', '23:59:59']"
                :picker-options="pickerOptions"
                range-separator="-"
                start-placeholder="事件开始时间"
                end-placeholder="事件结束时间"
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
          avatar-field="avatarUrl" title-field="selfId" fallback-field="eventText"
          :fields="mobileFields"
          :detail-fields="[{label:'会话ID',prop:'sessionId'},{label:'记录时间',prop:'createTime'}]">
        <template #header="{row}">
          <el-tag size="mini" :type="row.online ? 'success' : 'info'" effect="plain">{{ formatOnline(row) }}</el-tag>
        </template>
        <template #actions="{row}">
          <el-button size="small" @click="showRaw(row)">原始事件</el-button>
        </template>
      </mobile-record-list>

      <el-table v-show="!isMobileView" tooltip-effect="light" :data="tableData" v-loading="tableLoading" border
                stripe max-height="800" size="small" ref="dataTable" highlight-current-row>
        <el-table-column :fixed="!isMobileView" label="序号" width="45" align="center">
          <template slot-scope="scope">{{ scope.$index + 1 }}</template>
        </el-table-column>
        <el-table-column label="机器人QQ" min-width="150" :fixed="!isMobileView">
          <template slot-scope="{row}">
            <multi-cell :image-url="row.avatarUrl" :text-list="[row.selfId]"
                        :title-list="[`QQ：${row.selfId}`]"></multi-cell>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="80" align="center">
          <template slot-scope="{row}">
            <el-tag size="mini" :type="row.online ? 'success' : 'info'" effect="plain">{{ formatOnline(row) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="事件类型" prop="eventText" width="110" align="center" show-tooltip-when-overflow/>
        <el-table-column label="事件时间" width="170" align="center">
          <template slot-scope="{row}">{{ formatTime(row.eventTime) }}</template>
        </el-table-column>
        <el-table-column label="会话ID" prop="sessionId" min-width="220" show-tooltip-when-overflow/>
        <el-table-column label="记录时间" prop="createTime" width="170" align="center" show-tooltip-when-overflow/>
        <el-table-column label="原始事件" width="110" align="center">
          <template slot-scope="{row}">
            <el-button type="text" size="small" @click="showRaw(row)">查看</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-box">
        <el-pagination v-bind="responsivePagination(pagination)" @size-change="sizeChange" @current-change="currentChange" />
      </div>
    </basic-container>
  </div>
</template>

<script>
import { searchBotOnlineRecord } from '@/api/system'
import MultiCell from '@/components/multi-cell.vue'

const WEEK_MILLIS = 7 * 24 * 60 * 60 * 1000

function buildRecentRange(offset) {
  const end = new Date()
  const start = new Date(end.getTime() - offset)
  return [start, end]
}

export default {
  name: 'BotOnlineRecord',
  components: {
    MultiCell
  },
  data() {
    return {
      tableLoading: false,
      subTypeList: [
        { value: 'connect', label: '连接建立' },
        { value: 'enable', label: 'QQ 登录' },
        { value: 'disable', label: 'QQ 退出' }
      ],
      queryFormObj: {
        selfId: '',
        subType: '',
        // 默认只查询近一周
        datetimerange: [Date.now() - WEEK_MILLIS, Date.now()]
      },
      pickerOptions: {
        shortcuts: [{
          text: '近一天',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(24 * 60 * 60 * 1000))
          }
        }, {
          text: '近一周',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(WEEK_MILLIS))
          }
        }, {
          text: '近一个月',
          onClick(picker) {
            picker.$emit('pick', buildRecentRange(30 * 24 * 60 * 60 * 1000))
          }
        }, {
          text: '今天',
          onClick(picker) {
            const end = new Date()
            end.setHours(23, 59, 59)
            const start = new Date()
            start.setHours(0, 0, 0)
            picker.$emit('pick', [start, end])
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
    this.search()
  },
  computed: {
    mobileFields() {
      return [
        { label: '状态', format: this.formatOnline },
        { label: '事件', prop: 'eventText' },
        { label: '事件时间', format: row => this.formatTime(row.eventTime) }
      ]
    }
  },
  methods: {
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
      const range = this.queryFormObj.datetimerange || []
      const selfId = String(this.queryFormObj.selfId || '').trim()
      this.tableLoading = true
      searchBotOnlineRecord({
        selfId: selfId || null,
        subType: this.queryFormObj.subType || null,
        startTime: range[0] || null,
        endTime: range[1] || null,
        currentPage: this.pagination.currentPage,
        pageSize: this.pagination.pageSize
      }).then(({ data: { code, message, data } }) => {
        if (code !== 200) {
          return this.$message.error(message)
        }
        this.tableData = (data && data.records) || []
        this.pagination.total = (data && data.total) || 0
      }).finally(() => {
        this.tableLoading = false
      })
    },
    formatOnline(row) {
      return row && row.online ? '在线' : '离线'
    },
    formatTime(timestamp) {
      if (!timestamp) return ''
      const date = new Date(timestamp)
      if (Number.isNaN(date.getTime())) return ''
      const pad = value => String(value).padStart(2, '0')
      return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
    },
    showRaw(row) {
      const content = this.formatRaw(row && row.raw)
      this.$alert(`<pre class="bot-online-record-detail">${this.escapeHtml(content || '无原始数据')}</pre>`, '原始事件', {
        dangerouslyUseHTMLString: true,
        customClass: 'bot-online-record-detail-alert',
        confirmButtonText: '关闭'
      })
    },
    formatRaw(raw) {
      if (!raw) return ''
      try {
        return JSON.stringify(JSON.parse(raw), null, 2)
      } catch (e) {
        return raw
      }
    },
    escapeHtml(text) {
      return String(text)
          .replace(/&/g, '&amp;')
          .replace(/</g, '&lt;')
          .replace(/>/g, '&gt;')
          .replace(/"/g, '&quot;')
          .replace(/'/g, '&#39;')
    }
  }
}
</script>

<style lang="scss" scoped>
#BotOnlineRecord {
  .form-date-picker {
    width: 372px;
    max-width: 100%;
  }
}
</style>

<style lang="scss">
.bot-online-record-detail-alert {
  width: 720px;
  max-width: 92%;

  .bot-online-record-detail {
    margin: 0;
    max-height: 60vh;
    overflow: auto;
    white-space: pre-wrap;
    word-break: break-all;
    font-family: Consolas, Monaco, 'Courier New', monospace;
    font-size: 12px;
    line-height: 1.6;
  }
}
</style>
