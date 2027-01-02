<template>
  <div id="ChatRecord">
    <basic-container>
      <el-row>
        <query-form :model="queryFormObj" inline ref="queryForm" size="small">
          <el-form-item prop="messageType">
            <el-select placeholder="消息类型" v-model="queryFormObj.messageType" class="form-input" @change="handleMessageTypeChange">
              <el-option v-for="(value,key) in typeMap" :key="key" :value="key" :label="value">
<!--                <span :class="key === 'private' ? 'danger-text' : ''">{{ value }}</span>-->
                <span>{{ value }}</span>
              </el-option>
            </el-select>
          </el-form-item>
          <el-form-item prop="groupId" v-show="isQueryGroup">
            <group-select v-model="queryFormObj.groupId" width="180px" placeholder="输入群号或群名" :limit="-1"/>
          </el-form-item>
          <el-form-item prop="selfId">
            <el-autocomplete class="form-input" v-model="queryFormObj.selfId"  :fetch-suggestions="(v,cb) =>{fetchUsers(v,cb,'selfIds')}"
                             clearable
                             popper-class="adaptive-width-autocomplete-popper"
                             placeholder="机器人QQ号"
                             :maxlength="30">
            </el-autocomplete>
          </el-form-item>
          <el-form-item prop="userId" v-show="isQueryGroup">
            <el-autocomplete class="form-input" v-model="queryFormObj.userId"  :fetch-suggestions="(v,cb) =>{fetchUsers(v,cb,'userIds')}"
                             clearable
                             popper-class="adaptive-width-autocomplete-popper"
                             placeholder="消息发送人QQ"
                             :maxlength="30">
            </el-autocomplete>
          </el-form-item>
          <el-form-item prop="targetId" v-show="!isQueryGroup">
            <el-autocomplete class="form-input" v-model="queryFormObj.targetId"  :fetch-suggestions="(v,cb) =>{fetchUsers(v,cb,'userIds')}"
                             clearable
                             popper-class="adaptive-width-autocomplete-popper"
                             placeholder="私聊对话人QQ"
                             :maxlength="30">
            </el-autocomplete>
          </el-form-item>
          <el-form-item prop="content">
            <el-input placeholder="消息内容" v-model="queryFormObj.content" class="form-input" maxlength="1000" clearable></el-input>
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
                start-placeholder="发送开始时间"
                end-placeholder="发送结束时间"
                align="right">
            </el-date-picker>
          </el-form-item>

        </query-form>
      </el-row>
      <el-row class="query-form-option-buts">
        <el-button type="primary" size="small" @click="search" plain
                   icon="el-icon-search">查询</el-button>
<!--        <el-button type="primary" size="small" @click="exportAsExcel" :loading="exportLoading" plain>导出</el-button>-->
        <el-button type="primary" size="small" @click="resetQueryForm" plain
        icon="el-icon-refresh-right">重置</el-button>
      </el-row>
    </basic-container>


    <basic-container>
      <mobile-record-list v-if="isMobileView" :rows="tableData" :loading="tableLoading"
          title-field="nickname" fallback-field="userId" avatar-field="userAvatarUrl"
          :fields="[{label:'发送时间',format:row=>this.formatSendTime(row.time)},{label:'发送人',prop:'userId'},{label:isQueryGroup ? '群名称' : '对话人',prop:isQueryGroup ? 'groupName' : 'targetId'}]"
          :detail-fields="[{label:'群号',prop:'groupId'},{label:'群内昵称',prop:'card'},{label:'机器人',prop:'selfId'},{label:'消息类型',format:row=>typeMap[row.messageType]}]">
        <template #summary="{row}"><div class="mobile-record-text">{{row.content}}</div></template>
        <template #actions="{row}">
          <el-button size="small" @click="view(row)">查看消息</el-button>
          <el-button size="small" @click="positioningContext(row)">定位到聊天</el-button>
          <el-button size="small" @click="showRaw(row)">原始报文</el-button>
        </template>
      </mobile-record-list>
      <el-table v-show="!isMobileView" tooltip-effect="light" :data="tableData" v-loading="tableLoading" border
                stripe max-height="800" size="small" ref="dataTable" highlight-current-row >
        <el-table-column :fixed="!isMobileView" label="序号" width="45" align="center">
          <template slot-scope="scope">{{scope.$index+1}}</template>
        </el-table-column>
        <el-table-column label="操作" width="100" align="center" :fixed="!isMobileView">
          <template slot-scope="{row}">
            <el-button type="text" size="small" @click="showRaw(row)">原始报文</el-button>
            <el-button type="text" size="small" @click="positioningContext(row)">定位到聊天</el-button>
          </template>
        </el-table-column>
        <el-table-column label="消息" prop="content" min-width="300" show-tooltip-when-overflow>
          <template slot-scope="{row}">
            <span class="chat-content" @click="view(row)">
              {{row.content}}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="发送时间" min-width="170" align="center">
          <template slot-scope="{row}">
            <div class="send-time-cell">
              <div>{{ formatSendDateTime(row.time) }}</div>
              <div class="send-time-cell__days-ago">{{ formatSendDaysAgo(row.time) }}</div>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="发送人" prop="userId" min-width="190" align="center" show-tooltip-when-overflow >
          <template slot-scope="{row}">
            <multi-cell :image-url="row.userAvatarUrl" :text-list="[row.userId,row.nickname]"
                        :title-list="[`QQ：${row.userId}`, `QQ昵称：${row.nickname}`]"></multi-cell>
          </template>
        </el-table-column>
        <el-table-column label="对话人" prop="targetId" min-width="190" align="center" show-tooltip-when-overflow v-if="!isQueryGroup">
          <template slot-scope="{row}">
            <multi-cell :image-url="row.targetAvatarUrl" :text-list="[row.targetId]"
                        :title-list="[`QQ：${row.targetId}`]"></multi-cell>
          </template>
        </el-table-column>
        <el-table-column label="发送人群昵称" prop="card" min-width="100" align="center" v-if="isQueryGroup"/>
        <el-table-column label="群号" prop="groupId" min-width="180" align="center" show-tooltip-when-overflow v-if="isQueryGroup">
          <template slot-scope="{row}">
            <multi-cell :text-list="[row.groupId,row.groupName]"
                        :title-list="[`群号：${row.groupId}`, `群名称：${row.groupName}`]"
                        :image-url="row.groupAvatarUrl"></multi-cell>
          </template>
        </el-table-column>
        <el-table-column label="机器人QQ" prop="selfId" min-width="130" align="center" show-tooltip-when-overflow >
          <template slot-scope="{row}">
            <multi-cell :image-url="row.selfAvatarUrl" :text-list="[row.selfId]"
                        :title-list="[`QQ：${row.selfId}`]"></multi-cell>
          </template>
        </el-table-column>
        <el-table-column label="消息类型" prop="messageType" min-width="70" align="center" show-tooltip-when-overflow>
          <template slot-scope="{row}">
            <span :class="row.messageType === 'private' ? 'danger-text' : ''">
              {{typeMap[row.messageType]}}
            </span>
          </template>
        </el-table-column>
      </el-table>
      <div class="pagination-box chat-record-pager">
        <el-button size="mini" icon="el-icon-arrow-left" :disabled="tableLoading || pagination.currentPage <= 1"
                   @click="prevPage">上一页</el-button>
        <span class="chat-record-pager__page">第 {{ pagination.currentPage }} 页</span>
        <el-button size="mini" :disabled="tableLoading || !pagination.hasNextPage"
                   @click="nextPage">下一页<i class="el-icon-arrow-right el-icon--right"></i></el-button>
        <el-select v-model="pagination.pageSize" size="mini" class="chat-record-pager__size" @change="sizeChange">
          <el-option v-for="size in pagination.pageSizes" :key="size" :label="`${size} 条/页`" :value="size"/>
        </el-select>
        <span v-if="pagination.total != null" class="chat-record-pager__total">共 {{ pagination.total }} 条</span>
      </div>
    </basic-container>
    <raw-message-dialog ref="rawMessageDialog"></raw-message-dialog>
    <chat-view ref="chatView"></chat-view>
    <chat-context-drawer ref="chatContextDrawer"></chat-context-drawer>
  </div>
</template>
<script>
import ChatView from "@/components/dialog/chat-view";
import {searchV2 as searchApiV2, selectExtendV2} from "@/api/chat-record";
import { getStore,setStore } from "@/util/store.js";
import MultiCell from "@/components/multi-cell.vue";
import GroupSelect from "@/components/select/group-select.vue";
import ChatContextDrawer from "./chat-context-drawer.vue";
import RawMessageDialog from "@/components/dialog/raw-message-dialog.vue";
import {formatDateTime, formatDaysAgo} from "@/util/date";
export default {
  name:'ChatRecord',
  components:{
    MultiCell,
    ChatView,
    GroupSelect,
    ChatContextDrawer,
    RawMessageDialog
  },
  data(){
    return{
      tableLoading:false,
      exportLoading:false,
      queryFormObj:{
        content:'',
        messageType:'group',
        userId:'',
        groupId:'',
        targetId:'',
        nickName:'',
        selfId:'',
        datetimerange:[]
      },
      pickerOptions: {
        shortcuts: [{
          text: '今天',
          onClick(picker) {
            const end = new Date();
            end.setHours(23)
            end.setMinutes(59)
            end.setSeconds(59)
            const start = new Date();
            start.setHours(0)
            start.setMinutes(0)
            start.setSeconds(0)
            picker.$emit('pick', [start, end]);
          }
        },{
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
        }, {
          text: '近三个月',
          onClick(picker) {
            const end = new Date();
            const start = new Date();
            start.setTime(start.getTime() - 3600 * 1000 * 24 * 90);
            picker.$emit('pick', [start, end]);
          }
        }, {
          text: '近六个月',
          onClick(picker) {
            const end = new Date();
            const start = new Date();
            start.setTime(start.getTime() - 3600 * 1000 * 24 * 180);
            picker.$emit('pick', [start, end]);
          }
        }, {
          text: '近一年',
          onClick(picker) {
            const end = new Date();
            const start = new Date();
            start.setTime(start.getTime() - 3600 * 1000 * 24 * 365);
            picker.$emit('pick', [start, end]);
          }
        }, {
          text: '近两年',
          onClick(picker) {
            const end = new Date();
            const start = new Date();
            start.setTime(start.getTime() - 3600 * 1000 * 24 * (365*2));
            picker.$emit('pick', [start, end]);
          }
        }]
      },
      typeList:[{
        value:'private',
        label:'私聊'
      },{
        value:'group',
        label:'群聊'
      }],
      typeMap:{
        private:'私聊',
        group:'群聊'
      },
      tableData:[],
      // 预留：是否统计总数，开启后后端返回 total
      needCount:false,
      pagination:{
        currentPage: 1,
        pageSizes: [5, 10, 30, 50, 100, 500],
        pageSize: 5,
        total: null,
        hasNextPage: false
      },
      hisKey:'search-chat-his'
    }
  },
  created() {

  },
  computed:{
    isQueryGroup(){
      return this.queryFormObj.messageType === 'group'
    },
  },
  methods:{
    /** 发送时间原值：yyyy-MM-dd HH:mm:ss */
    formatSendDateTime(value){
      return formatDateTime(value)
    },
    /** 发送时间相对文案：今天/昨天/X天前 */
    formatSendDaysAgo(value){
      return formatDaysAgo(value)
    },
    /** 移动端卡片：原值与相对天数分两行展示 */
    formatSendTime(value){
      return [this.formatSendDateTime(value), this.formatSendDaysAgo(value)].filter(Boolean).join('\n')
    },
    handleMessageTypeChange(){
      if (!this.isQueryGroup) {
        this.queryFormObj.groupId = ''
        this.queryFormObj.userId = ''
      }
    },
    fetchUsers(v,cb,field){
      let his = getStore({
        name:this.hisKey
      }) || {}
      // 历史数据存的是数组；兼容此前误存成 Set（JSON 序列化后变成 {}）的数据
      const history = Array.isArray(his[field]) ? his[field] : []
      let users = history
        .filter(s => s !== null && s !== undefined && s !== '')
        .map(s => ({ value: String(s) }))
      v = v ? v.toString() : ''
      let results = v ? users.filter((restaurant) => {
        return restaurant.value.toLowerCase().indexOf(v.toLowerCase()) !== -1;
      }) : users;
      cb(results);
    },
    search(){
      this.pagination.currentPage = 1
      this.selectTableData()
      this.saveLocalStory()
    },
    saveLocalStory(){
      let his = getStore({
        name: this.hisKey
      }) || {}
      // localStorage 只能存数组，Set 序列化后会变成 {}，这里统一用数组存取
      let userIds = new Set(Array.isArray(his.userIds) ? his.userIds : [])
      if (this.queryFormObj.userId) {
        userIds.add(this.queryFormObj.userId)
      }
      let selfIds = new Set(Array.isArray(his.selfIds) ? his.selfIds : [])
      if (this.queryFormObj.selfId) {
        selfIds.add(this.queryFormObj.selfId)
      }
      setStore({
        name:this.hisKey,
        content:{
          userIds: Array.from(userIds),
          selfIds: Array.from(selfIds)
        }
      })
    },
    positioningContext(row){
      this.$refs.chatContextDrawer.open(row)
    },
    showRaw(row){
      selectExtendV2({
        chatId:row.id,
        groupId:row.groupId,
        userId:row.userId,
        messageType:row.messageType,
        selfId:row.selfId,
      }).then(({data:{data}})=>{
        this.$refs.rawMessageDialog.open(data ? data.rawWsMessage : null)
      }).catch(e =>{
        this.$message.error(e.toString())
      })
    },
    view(row){
      this.$refs.chatView.open([row])
    },
    exportAsExcel(){

    },
    resetQueryForm(){
      this.$refs.queryForm.resetFields()
    },
    sizeChange(v){
      this.pagination.pageSize = v
      this.pagination.currentPage = 1
      this.selectTableData()
    },
    prevPage(){
      if (this.tableLoading || this.pagination.currentPage <= 1) {
        return
      }
      this.pagination.currentPage--
      this.selectTableData()
    },
    nextPage(){
      if (this.tableLoading || !this.pagination.hasNextPage) {
        return
      }
      this.pagination.currentPage++
      this.selectTableData()
    },
    resolveHasNextPage(data){
      if (this.needCount && data.total != null) {
        return this.pagination.currentPage * this.pagination.pageSize < data.total
      }
      return this.tableData.length >= this.pagination.pageSize
    },
    selectTableData(){
      this.tableLoading = true
      return searchApiV2({
        ...this.queryFormObj,
        currentPage:this.pagination.currentPage,
        pageSize:this.pagination.pageSize,
        needCount:this.needCount
      }).then(({data:{code,message,data}})=>{
        if(code !== 200){
          return this.$message.error(message)
        }
        this.tableData = data.list || []
        if (this.needCount) {
          this.pagination.total = data.total
        }
        // 上一页刚好满页时下一页可能为空，自动退回上一页
        if (!this.tableData.length && this.pagination.currentPage > 1) {
          this.pagination.currentPage--
          return this.selectTableData()
        }
        this.pagination.hasNextPage = this.resolveHasNextPage(data)
      }).finally(()=>{
        this.tableLoading = false
      })
    }
  }
}
</script>
<style lang="scss" scoped>
#ChatRecord{
  .form-date-picker{
    width: 372px;
    max-width: 100%;
  }
  // 发送时间：原值 + 相对天数分两行展示
  .send-time-cell{
    line-height: 18px;

    &__days-ago{
      font-size: 12px;
      color: #909399;
    }
  }
  .chat-record-pager{
    display: flex;
    align-items: center;
    justify-content: center;
    flex-wrap: wrap;
    gap: 8px;

    &__page,
    &__total{
      font-size: 13px;
      color: #606266;
      white-space: nowrap;
    }
    &__total{
      color: #909399;
    }
    &__size{
      width: 100px;
    }
  }
}
</style>