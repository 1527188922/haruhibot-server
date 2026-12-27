<template>
  <span class="top-logs-trigger" @click="handleOpen">
    <el-badge :value="logsFlag?'':logsLen"
              :max="99">
      <i class="icon-rizhi1"></i>
    </el-badge>
    <el-dialog title="错误日志（近24小时）"
               :visible.sync="box"
               :width="isMobileView ? '92%' : '60%'"
               :fullscreen="isMobileView"
               custom-class="top-logs-dialog"
               append-to-body
               @open="loadLogs">
      <div v-loading="loading">
        <mobile-record-list v-if="isMobileView"
                            :rows="logsList"
                            row-key="id"
                            title-field="businessModule"
                            fallback-field="level"
                            :fields="[{label:'时间',prop:'createTime'},{label:'来源',format:formatSource}]"
                            :detail-fields="[{label:'线程',prop:'threadName'},{label:'请求',format:formatRequest}]">
          <template #header="{row}">
            <el-tag size="mini" type="danger" effect="plain">{{ row.level }}</el-tag>
          </template>
          <template #summary="{row}">
            <div class="top-log-message">{{ row.message }}</div>
          </template>
          <template #details="{row}">
            <div v-if="row.throwable" class="top-log-stack">
              <div class="top-log-stack__label">异常堆栈</div>
              <pre>{{ row.throwable }}</pre>
            </div>
          </template>
        </mobile-record-list>
        <el-table v-else
                  :data="logsList"
                  size="small">
          <el-table-column prop="level"
                           label="类型"
                           width="70">
          </el-table-column>
          <el-table-column label="来源"
                           width="180"
                           show-overflow-tooltip>
            <template slot-scope="{row}">{{ formatSource(row) }}</template>
          </el-table-column>
          <el-table-column prop="message"
                           show-overflow-tooltip
                           label="内容">
          </el-table-column>
          <el-table-column prop="throwable"
                           show-overflow-tooltip
                           label="错误堆栈">
          </el-table-column>
          <el-table-column prop="createTime"
                           label="时间"
                           width="180">
          </el-table-column>
        </el-table>
      </div>
      <span slot="footer">
        <el-button size="small"
                   @click="box = false">关闭</el-button>
        <el-button type="primary"
                   size="small"
                   @click="goMore">更多</el-button>
      </span>
    </el-dialog>
  </span>
</template>

<script>
import { mapGetters } from "vuex";
export default {
  name: "top-logs",
  data () {
    return {
      box: false,
      loading: false,
      refreshTimer: null
    };
  },
  created () { },
  mounted () {
    this.loadLogs();
    this.refreshTimer = setInterval(() => this.loadLogs(), 60 * 1000);
  },
  beforeDestroy () {
    if (this.refreshTimer) {
      clearInterval(this.refreshTimer);
      this.refreshTimer = null;
    }
  },
  computed: {
    ...mapGetters(['logsList', "logsFlag", "logsLen"])
  },
  props: [],
  methods: {
    handleOpen () {
      this.box = true;
    },
    loadLogs () {
      if (this.loading) return;
      this.loading = true;
      this.$store.dispatch("FetchRecentErrorLogs")
        .catch(() => { })
        .finally(() => {
          this.loading = false;
        });
    },
    goMore () {
      this.box = false;
      if (this.$route.path !== '/system/logs') {
        this.$router.push('/system/logs').catch(() => { });
      }
    },
    simplifyClassName (name) {
      if (!name) return '';
      const index = name.lastIndexOf('.');
      return index === -1 ? name : name.slice(index + 1);
    },
    formatSource (row) {
      const className = this.simplifyClassName(row.className);
      const method = row.methodName ? `#${row.methodName}` : '';
      if (className || method) {
        return `${className}${method}`;
      }
      if (row.requestUri) {
        return `${row.requestMethod ? `[${row.requestMethod}] ` : ''}${row.requestUri}`;
      }
      return row.businessModule || '-';
    },
    formatRequest (row) {
      if (!row.requestUri) return '';
      const method = row.requestMethod ? `[${row.requestMethod}] ` : '';
      return `${method}${row.requestUri}`;
    }
  }
};
</script>

<style lang="scss" scoped>
.top-logs-trigger {
  display: inline-flex;
  align-items: center;
  height: 100%;
  cursor: pointer;

  // el-badge 默认 inline-block + vertical-align: middle 会按基线对齐导致图标下移，
  // 这里改成 flex 居中，并让角标容器撑满顶栏高度以保持角标定位
  ::v-deep .el-badge {
    display: inline-flex;
    align-items: center;
    height: 100%;
    vertical-align: top;

    i {
      line-height: 1;
    }
  }
}

.top-log-message {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.5;
  font-size: 13px;
  color: #606266;
}

.top-log-stack {
  margin-top: 8px;

  &__label {
    margin-bottom: 4px;
    font-size: 12px;
    color: #909399;
  }

  pre {
    margin: 0;
    padding: 8px;
    max-height: 240px;
    overflow: auto;
    border-radius: 4px;
    background: #f5f7fa;
    font-size: 12px;
    line-height: 1.5;
    white-space: pre-wrap;
    word-break: break-all;
  }
}
</style>

<style lang="scss">
.top-logs-dialog {
  .el-dialog__body {
    max-height: 60vh;
    overflow-y: auto;
  }
}

// 手机端整屏展示，body 独立滚动，底部按钮保留安全区
@media screen and (max-width: 767.98px) {
  .top-logs-dialog.el-dialog.is-fullscreen {
    position: fixed;
    top: 0;
    right: 0;
    bottom: 0;
    left: 0;
    width: 100% !important;
    max-width: 100% !important;
    height: 100% !important;
    margin: 0 !important;
    border-radius: 0;
    display: flex;
    flex-direction: column;
    overflow: hidden;

    .el-dialog__header {
      flex: 0 0 auto;
      padding: 14px 16px 8px;
    }

    .el-dialog__body {
      display: flex;
      flex-direction: column;
      flex: 1 1 auto;
      min-height: 0;
      max-height: none;
      padding: 8px 10px;
      overflow-y: auto;
      -webkit-overflow-scrolling: touch;
    }

    .el-dialog__footer {
      flex: 0 0 auto;
      padding: 8px 16px calc(12px + env(safe-area-inset-bottom));
    }

    .el-dialog__footer .el-button {
      min-height: 40px;
      min-width: 88px;
    }
  }
}
</style>
