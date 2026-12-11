<template>
  <div id="CustomReplyGroup">
    <basic-container>
      <div class="stats-row">
        <div class="stat-card">
          <div class="stat-card__label">正则总数</div>
          <div class="stat-card__value">{{stats.regexTotal}}</div>
          <div class="stat-card__hint">一条正则 = 一组随机回复</div>
        </div>
        <div class="stat-card">
          <div class="stat-card__label">启用中正则</div>
          <div class="stat-card__value">{{stats.enabledRegexTotal}}</div>
          <div class="stat-card__hint">整组全启用 {{stats.allEnabledRegexTotal}}</div>
        </div>
        <div class="stat-card is-clickable" title="只看整组禁用的正则" @click="filterStatus('all_off')">
          <div class="stat-card__label">整组禁用</div>
          <div class="stat-card__value">{{stats.allDisabledRegexTotal}}</div>
          <div class="stat-card__hint">点击筛选</div>
        </div>
        <div class="stat-card">
          <div class="stat-card__label">配置混合</div>
          <div class="stat-card__value">{{stats.mixedRegexTotal}}</div>
          <div class="stat-card__hint">组内类型/范围/@要求不一致</div>
        </div>
        <div class="stat-card">
          <div class="stat-card__label">回复总数</div>
          <div class="stat-card__value">{{stats.replyTotal}}</div>
          <div class="stat-card__hint">启用中 {{stats.enabledReplyTotal}}</div>
        </div>
      </div>

      <div class="toolbar">
        <el-input v-model="query.regex" class="toolbar__input" size="small" maxlength="500" clearable
                  placeholder="正则关键字" @keyup.enter.native="search"></el-input>
        <el-input v-model="query.reply" class="toolbar__input" size="small" maxlength="500" clearable
                  placeholder="回复内容 / 文件路径" @keyup.enter.native="search"></el-input>
        <el-select v-model="query.cqType" class="toolbar__select" size="small" clearable
                   placeholder="消息类型" @change="search">
          <el-option v-for="o in cqTypeOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
        </el-select>
        <el-select v-model="query.messageType" class="toolbar__select" size="small" clearable
                   placeholder="触发范围" @change="search">
          <el-option v-for="o in messageTypeOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
        </el-select>
        <el-select v-model="query.atBotMode" class="toolbar__select" size="small" clearable
                   placeholder="@机器人" @change="search">
          <el-option v-for="o in atBotOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
        </el-select>
        <el-select v-model="query.status" class="toolbar__select" size="small" clearable
                   placeholder="组状态" @change="search">
          <el-option v-for="o in statusOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
        </el-select>
        <el-button size="small" type="primary" plain icon="el-icon-search" @click="search">查询</el-button>
        <el-button size="small" plain icon="el-icon-refresh-right" @click="resetQuery">重置</el-button>
      </div>

      <div class="toolbar toolbar--actions">
        <el-button size="small" type="primary" plain icon="el-icon-plus" @click="openAddGroup">新增正则</el-button>
        <el-button size="small" plain icon="el-icon-edit-outline" :disabled="!selectedRegexes.length"
                   @click="openBatch(selectedRegexes)">
          批量修改<span v-if="selectedRegexes.length">（{{selectedRegexes.length}}）</span>
        </el-button>
        <el-button size="small" type="danger" plain icon="el-icon-delete" :disabled="!selectedRegexes.length"
                   @click="removeGroups(selectedRegexes)">删除选中正则</el-button>
        <span class="toolbar__spacer"></span>
        <el-button size="small" plain icon="el-icon-refresh" :loading="refreshLoading" @click="refreshCache">刷新缓存</el-button>
        <el-button size="small" plain icon="el-icon-delete-solid" :loading="cleanupLoading" @click="cleanupFiles">清理无用文件</el-button>
      </div>
    </basic-container>

    <basic-container>
      <div class="split">
        <group-list class="split__list"
                    :groups="groups"
                    :total="total"
                    :current-regex="currentRegex"
                    :selected="selectedRegexes"
                    :loading="groupsLoading"
                    :loading-more="loadingMore"
                    :has-more="hasMore"
                    :order-by="query.orderBy"
                    @select="selectGroup"
                    @check="onCheckGroup"
                    @sort="changeSort"
                    @load-more="loadGroups()"></group-list>

        <group-detail class="split__detail"
                      :regex="currentRegex"
                      :detail="detail"
                      :loading="detailLoading"
                      @batch="openBatchForGroup"
                      @toggle-group="toggleGroup"
                      @delete-group="removeGroups"
                      @add="openAddReply"
                      @edit="editRow"
                      @copy="copyRow"
                      @remove="removeRow"
                      @toggle-row="toggleRow"></group-detail>
      </div>
    </basic-container>

    <reply-dialog ref="replyDialog" @saved="onReplySaved"></reply-dialog>
    <group-batch-dialog ref="batchDialog" @submitted="onBatchSubmitted"></group-batch-dialog>
  </div>
</template>

<script>
import {
  batchUpdate,
  cleanupFiles as cleanupFilesApi,
  deleteBatch,
  deleteGroups,
  groupDetail,
  groupSearch,
  loadUploadTypes,
  refresh as refreshApi,
  stats as statsApi,
  updateStatus
} from "@/api/custom-reply-group";
import {
  AT_BOT_MODE_OPTIONS,
  buildCqTypeOptions
} from "@/util/custom-reply";
import {
  FILTER_MESSAGE_TYPE_OPTIONS,
  GROUP_STATUS_OPTIONS
} from "@/util/custom-reply-group";
import GroupList from "./components/group-list";
import GroupDetail from "./components/group-detail";
import GroupBatchDialog from "./components/group-batch-dialog";
import ReplyDialog from "./components/reply-dialog";

const EMPTY_STATS = {
  regexTotal: 0,
  enabledRegexTotal: 0,
  allEnabledRegexTotal: 0,
  allDisabledRegexTotal: 0,
  mixedRegexTotal: 0,
  replyTotal: 0,
  enabledReplyTotal: 0
};

export default {
  name: "CustomReplyGroup",
  components: {
    GroupList,
    GroupDetail,
    GroupBatchDialog,
    ReplyDialog
  },
  data() {
    return {
      stats: Object.assign({}, EMPTY_STATS),
      query: {
        regex: '',
        reply: '',
        cqType: '',
        messageType: '',
        atBotMode: '',
        status: '',
        orderBy: 'recent'
      },
      messageTypeOptions: FILTER_MESSAGE_TYPE_OPTIONS,
      atBotOptions: AT_BOT_MODE_OPTIONS.map(o => ({ value: o.value, label: o.label })),
      statusOptions: GROUP_STATUS_OPTIONS,
      uploadTypes: [],
      groups: [],
      total: 0,
      pageSize: 20,
      groupsLoading: false,
      loadingMore: false,
      selectedRegexes: [],
      currentRegex: '',
      detail: this.emptyDetail(),
      detailLoading: false,
      refreshLoading: false,
      cleanupLoading: false
    };
  },
  computed: {
    cqTypeOptions() {
      return buildCqTypeOptions(this.uploadTypes);
    },
    // 分页的 total 已经是正则数，这里只能靠已加载条数判断
    hasMore() {
      return this.groups.length < this.total;
    }
  },
  mounted() {
    this.fetchStats();
    this.loadGroups({ reset: true });
    loadUploadTypes().then(types => {
      this.uploadTypes = types;
    });
  },
  methods: {
    emptyDetail() {
      return { regex: '', total: 0, truncated: false, records: [] };
    },
    fetchStats() {
      statsApi().then(({ data }) => {
        if (data.code === 200 && data.data) {
          this.stats = data.data;
        }
      }).catch(() => {
        // 统计失败不影响浏览
      });
    },
    buildQuery() {
      const query = {};
      Object.keys(this.query).forEach(key => {
        const value = this.query[key];
        if (value !== '' && value !== null && value !== undefined) {
          query[key] = value;
        }
      });
      return query;
    },
    nextPage() {
      return Math.floor(this.groups.length / this.pageSize) + 1;
    },
    /**
     * @param reset true 时从第一页重新查，false 时往后追加
     */
    loadGroups({ reset = false, keepSelection = false } = {}) {
      if (this.groupsLoading || this.loadingMore) {
        return Promise.resolve();
      }
      if (reset) {
        this.groupsLoading = true;
      } else {
        this.loadingMore = true;
      }
      const currentPage = reset ? 1 : this.nextPage();
      return groupSearch(Object.assign(this.buildQuery(), { currentPage, pageSize: this.pageSize }))
        .then(({ data }) => {
          if (data.code !== 200) {
            this.$message.error(data.message);
            return;
          }
          const records = (data.data && data.data.records) || [];
          this.total = (data.data && data.data.total) || 0;
          this.groups = reset ? records : this.groups.concat(records);
          if (reset && !keepSelection) {
            // 筛选条件变了：已勾选的正则可能不在结果里，剔除掉避免误操作
            this.selectedRegexes = this.selectedRegexes.filter(regex =>
              this.groups.some(g => g.regex === regex));
          }
          this.ensureSelection();
        })
        .catch(e => {
          this.$message.error(e.message);
        })
        .finally(() => {
          this.groupsLoading = false;
          this.loadingMore = false;
        });
    },
    /**
     * 当前选中的组不在列表里时（首次进入、被删空、搜索过滤掉了），自动选第一组，
     * 右侧不留空白；列表也空了就回到"未选中"引导态
     */
    ensureSelection() {
      if (this.currentRegex && this.groups.some(g => g.regex === this.currentRegex)) {
        return;
      }
      const first = this.groups.length ? this.groups[0].regex : '';
      this.currentRegex = '';
      this.detail = this.emptyDetail();
      if (first) {
        this.selectGroup(first, true);
      }
    },
    selectGroup(regex, force) {
      if (!force && regex === this.currentRegex) {
        return;
      }
      this.currentRegex = regex;
      this.loadDetail(regex);
    },
    loadDetail(regex) {
      if (!regex) {
        this.detail = this.emptyDetail();
        return Promise.resolve();
      }
      this.detailLoading = true;
      return groupDetail({ regex })
        .then(({ data }) => {
          if (data.code !== 200) {
            this.$message.error(data.message);
            return;
          }
          // 切组较快时丢弃过期响应
          if (this.currentRegex !== regex) {
            return;
          }
          const detail = data.data || {};
          this.detail = {
            regex: detail.regex || regex,
            total: detail.total || 0,
            truncated: !!detail.truncated,
            // 统一成 0/1，取值异常按启用处理，避免开关卡在半截
            records: (detail.records || []).map(row => Object.assign({}, row, {
              deleted: row.deleted === 1 ? 1 : 0
            }))
          };
        })
        .catch(e => {
          this.$message.error(e.message);
        })
        .finally(() => {
          if (this.currentRegex === regex) {
            this.detailLoading = false;
          }
        });
    },
    /**
     * 写操作之后：统计 + 当前已加载的那几页都要重查（组的条数/状态/混合标记会变）
     */
    reloadVisible() {
      const pageSize = Math.min(Math.max(this.groups.length, this.pageSize), 200);
      return groupSearch(Object.assign(this.buildQuery(), { currentPage: 1, pageSize }))
        .then(({ data }) => {
          if (data.code !== 200) {
            this.$message.error(data.message);
            return;
          }
          this.total = (data.data && data.data.total) || 0;
          this.groups = (data.data && data.data.records) || [];
          this.ensureSelection();
        })
        .catch(e => {
          this.$message.error(e.message);
        });
    },
    search() {
      this.selectedRegexes = [];
      this.loadGroups({ reset: true });
    },
    resetQuery() {
      this.query = {
        regex: '',
        reply: '',
        cqType: '',
        messageType: '',
        atBotMode: '',
        status: '',
        orderBy: 'recent'
      };
      this.search();
    },
    /**
     * 排序换的是这一列的先后，不是筛选条件：等价于重新查第一页，
     * 已勾选的正则按 regex 保留（不用像其它筛选那样清空）
     */
    changeSort(orderBy) {
      if (!orderBy || orderBy === this.query.orderBy) {
        return;
      }
      this.query.orderBy = orderBy;
      this.loadGroups({ reset: true, keepSelection: true });
    },
    filterStatus(status) {
      this.query.status = status;
      this.search();
    },
    onCheckGroup(regex, checked) {
      if (checked) {
        if (this.selectedRegexes.indexOf(regex) === -1) {
          this.selectedRegexes.push(regex);
        }
      } else {
        this.selectedRegexes = this.selectedRegexes.filter(item => item !== regex);
      }
    },
    currentGroup() {
      return this.groups.find(g => g.regex === this.currentRegex) || null;
    },
    openAddGroup() {
      this.$refs.replyDialog.open(null);
    },
    openAddReply(regex) {
      this.$refs.replyDialog.open(null, false, regex);
    },
    editRow(row) {
      this.$refs.replyDialog.open(row);
    },
    copyRow(row) {
      this.$refs.replyDialog.open(row, true);
    },
    onReplySaved(regex) {
      this.fetchStats();
      this.reloadVisible().then(() => {
        // 保存的正则还在当前列表里就直接跳过去，否则保持当前选中
        if (regex && this.groups.some(g => g.regex === regex)) {
          this.selectGroup(regex, true);
        } else {
          this.loadDetail(this.currentRegex);
        }
      });
    },
    toggleRow(row, deleted) {
      const previous = row.deleted;
      // 先改本地值开关才会动（el-switch 是受控组件），失败再回滚
      row.deleted = deleted;
      this.$set(row, 'switchLoading', true);
      updateStatus({ id: row.id, deleted }).then(({ data }) => {
        if (data.code !== 200) {
          row.deleted = previous;
          this.$message.error(data.message);
          return;
        }
        this.$message.success(data.message);
        this.fetchStats();
        // 组的启用数、状态、混合标记都会变，必须重查列表
        this.reloadVisible();
      }).catch(e => {
        row.deleted = previous;
        this.$message.error(e.message);
      }).finally(() => {
        this.$set(row, 'switchLoading', false);
      });
    },
    removeRow(row) {
      this.$confirm(`确认删除 #${row.id} 这条回复？删掉后不可恢复。`, '删除回复', {
        confirmButtonText: '确定删除',
        cancelButtonText: '取消',
        type: 'warning'
      }).then(() => {
        return deleteBatch([{ id: row.id }]).then(({ data }) => {
          if (data.code !== 200) {
            return this.$message.error(data.message);
          }
          this.$message.success(data.message);
          this.fetchStats();
          this.reloadVisible().then(() => {
            this.loadDetail(this.currentRegex);
          });
        });
      }).catch(e => {
        if (e && e.message) {
          this.$message.error(e.message);
        }
      });
    },
    /**
     * 整组启停：一次 UPDATE 全覆盖，只重建一次缓存；不要在前端循环调单条接口
     */
    toggleGroup(regex, deleted) {
      batchUpdate({ regexList: [regex], deleted }).then(({ data }) => {
        if (data.code !== 200) {
          return this.$message.error(data.message);
        }
        this.$message.success(data.message);
        this.fetchStats();
        this.reloadVisible().then(() => {
          this.loadDetail(regex);
        });
      }).catch(e => {
        this.$message.error(e.message);
      });
    },
    openBatch(regexes) {
      if (!regexes || !regexes.length) {
        return;
      }
      // 只有"就一个正则且正好是当前选中的"才带现状，否则会串到别的组
      const isCurrent = regexes.length === 1 && regexes[0] === this.currentRegex;
      this.$refs.batchDialog.open(regexes, isCurrent ? this.currentGroup() : null,
        isCurrent ? this.detail.records : []);
    },
    openBatchForGroup(regex) {
      this.openBatch([regex]);
    },
    onBatchSubmitted() {
      this.selectedRegexes = [];
      this.fetchStats();
      this.reloadVisible().then(() => {
        this.loadDetail(this.currentRegex);
      });
    },
    removeGroups(regexes) {
      // 右侧「删除整组」传的是单个正则字符串，批量删除传的是数组，这里统一成数组
      const list = (Array.isArray(regexes) ? regexes : (regexes ? [regexes] : [])).slice();
      if (!list.length) {
        return;
      }
      const label = list.length === 1
        ? `正则「${list[0]}」下的全部回复`
        : `${list.length} 个正则下的全部回复`;
      this.$confirm(`确认删除${label}？删掉后不可恢复，磁盘文件由「清理无用文件」统一回收。`, '删除整组', {
        confirmButtonText: '确定删除',
        cancelButtonText: '取消',
        type: 'warning'
      }).then(() => {
        return deleteGroups(list).then(({ data }) => {
          if (data.code !== 200) {
            return this.$message.error(data.message);
          }
          this.$message.success(data.message);
          this.selectedRegexes = this.selectedRegexes.filter(regex => list.indexOf(regex) === -1);
          this.fetchStats();
          this.reloadVisible();
        });
      }).catch(e => {
        if (e && e.message) {
          this.$message.error(e.message);
        }
      });
    },
    refreshCache() {
      this.refreshLoading = true;
      refreshApi().then(({ data }) => {
        if (data.code !== 200) {
          return this.$message.error(data.message);
        }
        this.$message.success(data.message);
      }).catch(e => {
        this.$message.error(e.message);
      }).finally(() => {
        this.refreshLoading = false;
      });
    },
    /**
     * 换文件、删记录都不会自动删盘（同一文件可能被多条记录共用），
     * 这里统一回收"没有记录引用 + 24 小时未修改"的文件
     */
    cleanupFiles() {
      this.$confirm('将删除 customReply 目录下没有被任何记录引用、且 24 小时内没被修改过的媒体文件，删除后不可恢复，确认继续？',
        '清理无用文件', {
          confirmButtonText: '确定清理',
          cancelButtonText: '取消',
          type: 'warning'
        }).then(() => {
          this.cleanupLoading = true;
          cleanupFilesApi().then(({ data }) => {
            if (data.code !== 200) {
              return this.$message.error(data.message);
            }
            this.$message.success(data.message);
          }).catch(e => {
            this.$message.error(e.message);
          }).finally(() => {
            this.cleanupLoading = false;
          });
        }).catch(() => {
        });
    }
  }
};
</script>

<style lang="scss" scoped>
#CustomReplyGroup{
  .stats-row{
    display: flex;
    flex-wrap: wrap;
    gap: 12px;
    margin-bottom: 12px;
  }

  .stat-card{
    flex: 1 1 150px;
    min-width: 130px;
    padding: 10px 12px;
    background: #f5f7fa;
    border-radius: 4px;

    &.is-clickable{
      cursor: pointer;
      transition: background-color .15s;

      &:hover{
        background: #ecf5ff;
      }
    }

    &__label{
      font-size: 12px;
      color: #909399;
    }

    &__value{
      font-size: 22px;
      line-height: 1.4;
      color: #303133;
      font-weight: 500;
    }

    &__hint{
      font-size: 11px;
      color: #c0c4cc;
      line-height: 1.6;
    }
  }

  .toolbar{
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 8px;

    & + .toolbar{
      margin-top: 10px;
    }

    &__input{
      width: 180px;
    }

    &__select{
      width: 130px;
    }

    &__spacer{
      flex: 1;
    }
  }

  .toolbar--actions{
    padding-top: 10px;
    border-top: 1px solid #f0f2f5;
  }

  .split{
    display: flex;
    gap: 12px;
    // 头部/统计/工具条都是固定高度，剩下的交给两栏自己滚
    height: calc(100vh - 360px);
    min-height: 420px;
  }

  .split__list{
    flex: 0 0 300px;
    width: 300px;
  }

  .split__detail{
    flex: 1;
    min-width: 0;
  }
}

@media (max-width: 992px){
  #CustomReplyGroup{
    .split{
      flex-direction: column;
      height: auto;
    }

    .split__list{
      flex: none;
      width: 100%;
      height: 320px;
    }

    .split__detail{
      width: 100%;
      height: 480px;
    }
  }
}
</style>
