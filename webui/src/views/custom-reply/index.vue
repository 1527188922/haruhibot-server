<template>
  <div id="CustomReply">
    <basic-container>
      <el-row>
        <query-form :model="queryFormObj" inline ref="queryForm" size="small">
          <el-form-item prop="regex">
            <el-input placeholder="正则关键字" v-model="queryFormObj.regex" class="form-input" maxlength="500"
                      clearable @keyup.enter.native="search"></el-input>
          </el-form-item>
          <el-form-item prop="reply">
            <el-input placeholder="回复内容 / 文件路径" v-model="queryFormObj.reply" class="form-input" maxlength="500"
                      clearable @keyup.enter.native="search"></el-input>
          </el-form-item>
          <el-form-item prop="cqType">
            <el-select v-model="queryFormObj.cqType" class="form-input" clearable placeholder="消息类型">
              <el-option v-for="o in cqTypeOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
            </el-select>
          </el-form-item>
          <el-form-item prop="atBotMode">
            <el-select v-model="queryFormObj.atBotMode" class="form-input" clearable placeholder="触发@模式">
              <el-option v-for="o in atBotModeOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
            </el-select>
          </el-form-item>
          <el-form-item prop="messageType">
            <el-select v-model="queryFormObj.messageType" class="form-input" clearable placeholder="触发范围">
              <el-option v-for="o in filterMessageTypeOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
            </el-select>
          </el-form-item>
        </query-form>
      </el-row>
      <el-row class="query-form-option-buts">
        <el-button type="primary" size="small" @click="search" plain
                   icon="el-icon-search">查询</el-button>
        <el-button type="primary" size="small" @click="resetQueryForm" plain
                   icon="el-icon-refresh-right">重置</el-button>
      </el-row>
    </basic-container>
    <basic-container>
      <div class="data-table-option-buts">
        <el-button @click="add" type="primary" size="small" plain
                   icon="el-icon-plus">新增</el-button>
        <el-button @click="refreshCache" type="primary" size="small" plain
                   :loading="refreshLoading"
                   icon="el-icon-refresh">刷新缓存</el-button>
        <el-button @click="cleanupFiles" type="primary" size="small" plain
                   :loading="cleanupLoading"
                   icon="el-icon-delete-solid">清理无用文件</el-button>
        <el-button @click="deleteData" type="danger" size="small" plain
                   :disabled="deleteBatchDisabled"
                   icon="el-icon-delete">删除</el-button>
        <span class="option-tip">同一个正则配多条回复时会随机挑一条发送</span>
      </div>
      <el-table tooltip-effect="light" :data="tableData" v-loading="tableLoading" border
                stripe max-height="800" size="small" ref="dataTable" highlight-current-row
                @selection-change="handleSelectionChange">
        <el-table-column type="selection" width="50" align="center"></el-table-column>
        <el-table-column :fixed="!isMobileView" label="序号" width="45" align="center">
          <template slot-scope="scope">{{scope.$index+1}}</template>
        </el-table-column>
        <el-table-column :fixed="!isMobileView" label="操作" width="120" align="center">
          <template slot-scope="{row}">
            <el-button type="text" size="small" @click="edit(row)">修改</el-button>
            <el-button type="text" size="small" @click="copy(row)">复制新增</el-button>
          </template>
        </el-table-column>
        <el-table-column label="正则表达式" prop="regex" min-width="200">
          <template slot-scope="{row}">
            <div class="regex-cell" @click="edit(row)">
              <span class="regex-text">{{row.regex}}</span>
              <el-tag v-if="row.groupCount > 1" size="mini" type="warning" effect="plain">
                随机 {{row.groupCount}} 条
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="类型" prop="cqType" width="85" align="center">
          <template slot-scope="{row}">
            <el-tag size="mini" effect="plain" :type="cqTypeTagType(row.cqType)">{{cqTypeLabel(row.cqType)}}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="回复内容" min-width="240" show-tooltip-when-overflow>
          <template slot-scope="{row}">
            <span v-if="isText(row)" class="reply-text">{{row.reply}}</span>
            <span v-else class="reply-file">
              <img v-if="canThumb(row)" :src="replyPreviewUrl(row)" class="reply-thumb" alt=""
                   @error="onThumbError(row)"/>
              <i v-else class="el-icon-paperclip"></i>{{replyFileLabel(row)}}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="触发范围" min-width="150" align="center">
          <template slot-scope="{row}">
            <el-tag size="mini" effect="plain" :type="row.messageType ? 'warning' : ''">
              {{messageTypeLabel(row.messageType)}}
            </el-tag>
            <el-tag v-if="row.groupIds" size="mini" type="info" effect="plain">
              指定 {{splitGroupIds(row.groupIds).length}} 个群
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="@机器人" width="110" align="center">
          <template slot-scope="{row}">
            <el-tag size="mini" effect="plain" :type="atBotModeTagType(row.atBotMode)">{{atBotModeLabel(row.atBotMode)}}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="ID" prop="id" width="70" align="center"></el-table-column>
      </el-table>
      <div class="pagination-box">
        <el-pagination v-bind="responsivePagination(pagination)" @size-change="sizeChange" @current-change="currentChange" />
      </div>
    </basic-container>
    <edit-dialog ref="editDialog"></edit-dialog>
  </div>
</template>

<script>
import {
  cleanupFiles as cleanupFilesApi,
  loadUploadTypes,
  search as searchApi,
  refresh as refreshApi,
  deleteBatch
} from "@/api/custom-reply";
import {
  AT_BOT_MODE_OPTIONS,
  MESSAGE_TYPE_OPTIONS,
  buildCqTypeOptions,
  cqTypeLabel,
  cqTypeTagType,
  atBotModeLabel,
  atBotModeTagType,
  messageTypeLabel,
  replyFileLabel,
  replyPreviewUrl,
  splitGroupIds
} from "@/util/custom-reply";
import EditDialog from "./edit-dialog";

export default {
  name:'CustomReply',
  components:{
    EditDialog
  },
  data(){
    return{
      tableLoading:false,
      refreshLoading:false,
      cleanupLoading:false,
      atBotModeOptions: AT_BOT_MODE_OPTIONS,
      // 查询区的触发范围没有"全部"选项，清空即代表不筛选
      filterMessageTypeOptions: MESSAGE_TYPE_OPTIONS.filter(o => o.value),
      // 后端下发的类型列表（含中文名与扩展名），拿不到时退回本地兜底列表
      uploadTypes:[],
      // 缩略图加载失败的记录，避免每次都重新请求坏图
      thumbFailed:{},
      queryFormObj:{
        regex:'',
        reply:'',
        cqType:'',
        atBotMode:'',
        messageType:''
      },
      tableData:[],
      pagination:{
        currentPage: 1,
        pageSizes: [5, 10, 30, 50, 100, 500],
        pageSize: 10,
        layout: 'total, sizes, prev, pager, next, jumper',
        background: true,
        total: 0
      },
      multipleSelection: []
    }
  },
  computed:{
    cqTypeOptions(){
      return buildCqTypeOptions(this.uploadTypes)
    },
    deleteBatchDisabled(){
      return !this.multipleSelection || this.multipleSelection.length === 0
    }
  },
  mounted() {
    this.search()
    loadUploadTypes().then(types => {
      this.uploadTypes = types
    })
  },
  methods:{
    cqTypeLabel,
    cqTypeTagType,
    atBotModeLabel,
    atBotModeTagType,
    messageTypeLabel,
    replyFileLabel,
    replyPreviewUrl,
    splitGroupIds,
    isText(row){
      // 老数据 cq_type 为空等价 text
      return !row.cqType || row.cqType === 'text'
    },
    /**
     * 图片类型且有本地文件时才出缩略图
     */
    canThumb(row){
      return row.cqType === 'image' && !!row.relativePath && !this.thumbFailed[row.id]
    },
    onThumbError(row){
      this.$set(this.thumbFailed, row.id, true)
    },
    handleSelectionChange(val){
      this.multipleSelection = val
    },
    add(){
      this.$refs.editDialog.open(null)
    },
    edit(row){
      this.$refs.editDialog.open(row)
    },
    copy(row){
      this.$refs.editDialog.open(row, true)
    },
    deleteData(){
      if(this.deleteBatchDisabled){
        return
      }
      const ids = this.multipleSelection.map(row => row.id)
      this.$confirm(`确认删除选中的 ${ids.length} 条自定义回复？`, '提示', {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning'
      }).then(()=>{
        deleteBatch(this.multipleSelection).then(({data:{code,message}})=>{
          if(code !== 200){
            return this.$message.error(message)
          }
          this.search()
          this.$message.success(message)
        }).catch(e=>{
          this.$message.error(e.message)
        })
      })
    },
    refreshCache(){
      this.refreshLoading = true
      refreshApi().then(({data:{code,message}})=>{
        if(code !== 200){
          return this.$message.error(message)
        }
        this.$message.success(message)
      }).catch(e=>{
        this.$message.error(e.message)
      }).finally(()=>{
        this.refreshLoading = false
      })
    },
    /**
     * 换文件、删记录都不会自动删盘上的文件（同一文件可能被多条记录共用），
     * 由后端按"没有记录引用 + 24 小时以上"统一回收
     */
    cleanupFiles(){
      this.$confirm('将删除 customReply 目录下没有被任何记录引用、且 24 小时内没有被修改过的媒体文件，删除后不可恢复，确认继续？',
        '清理无用文件', {
          confirmButtonText: '确定清理',
          cancelButtonText: '取消',
          type: 'warning'
        }).then(()=>{
          this.cleanupLoading = true
          cleanupFilesApi().then(({data:{code,message}})=>{
            if(code !== 200){
              return this.$message.error(message)
            }
            this.$message.success(message)
          }).catch(e=>{
            this.$message.error(e.message)
          }).finally(()=>{
            this.cleanupLoading = false
          })
        }).catch(()=>{
        })
    },
    search(){
      this.pagination.currentPage = 1
      this.selectTableData()
    },
    resetQueryForm(){
      this.$refs.queryForm.resetFields()
    },
    sizeChange(v){
      this.pagination.pageSize = v
      this.selectTableData()
    },
    currentChange(v){
      this.pagination.currentPage = v
      this.selectTableData()
    },
    selectTableData(){
      this.tableLoading = true
      searchApi({
        ...this.queryFormObj,
        currentPage:this.pagination.currentPage,
        pageSize:this.pagination.pageSize
      }).then(({data:{data}})=>{
        this.tableData = data.records || []
        this.pagination.total = data.total
        // 数据重新拉取后旧的选中行已经失效，避免"删除"按钮停留在可用状态
        this.$refs.dataTable.clearSelection()
      }).catch(e=>{
        this.$message.error(e.message)
      }).finally(()=>{
        this.tableLoading = false
      })
    }
  }
}
</script>

<style lang="scss" scoped>
#CustomReply{
  .option-tip{
    margin-left: 12px;
    color: #909399;
    font-size: 12px;
  }
  .regex-cell{
    display: flex;
    align-items: center;
    gap: 6px;
    cursor: pointer;
  }
  .regex-text{
    font-family: Consolas, Monaco, monospace;
    color: #409EFF;
    word-break: break-all;
  }
  .reply-text{
    white-space: pre-wrap;
    word-break: break-all;
  }
  .reply-file{
    color: #606266;
    word-break: break-all;
    display: flex;
    align-items: center;
    gap: 4px;
  }
  .reply-thumb{
    width: 28px;
    height: 28px;
    object-fit: cover;
    border-radius: 3px;
    border: 1px solid #ebeef5;
    flex-shrink: 0;
  }
  .el-tag + .el-tag{
    margin-left: 4px;
  }
}
</style>
