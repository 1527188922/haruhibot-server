<template>
  <div id="CustomReplyBatchDialog">
    <el-dialog :visible.sync="visible" title="整组修改" :width="isMobileView ? '92%' : '600px'"
               :close-on-click-modal="false" @closed="reset">
      <div class="batch-tip">
        将作用于 <b>{{regexList.length}}</b> 个正则下的<b>全部回复</b>。
        整组修改只能改触发范围 / @机器人 / 状态 / 指定群这四项，
        回复内容、消息类型（文本/图片/音视频）不受影响（各条可以不同）。
      </div>

      <div v-if="currentText" class="batch-current">当前：{{currentText}}</div>

      <el-form size="small" :label-position="isMobileView ? 'top' : 'right'" label-width="90px">
        <el-form-item label="触发范围">
          <el-radio-group v-model="form.messageType" @change="onMessageTypeChange">
            <el-radio label="">不修改</el-radio>
            <el-radio v-for="o in messageTypeOptions" :key="o.value" :label="o.value">{{o.label}}</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="@机器人">
          <el-radio-group v-model="form.atBotMode">
            <el-radio label="">不修改</el-radio>
            <el-radio v-for="o in atBotOptions" :key="o.value" :label="o.value">{{o.label}}</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="状态">
          <el-radio-group v-model="form.deleted">
            <el-radio label="">不修改</el-radio>
            <el-radio v-for="o in statusOptions" :key="o.value" :label="o.value">{{o.label}}</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="指定群">
          <el-radio-group v-model="form.groupIds" :disabled="privateScope">
            <el-radio label="">不修改</el-radio>
            <el-radio label="all">不限群</el-radio>
            <el-radio label="custom">指定群</el-radio>
          </el-radio-group>
          <div v-if="form.groupIds === 'custom' && !privateScope" class="batch-groups">
            <group-select v-model="groupList" multiple :limit="0" placeholder="选择群，留空等于不限群"></group-select>
            <div class="batch-note">
              只在这些群里触发（仅群聊有效）；未勾选任何群时保存会按「不限群」处理。
            </div>
          </div>
          <div v-if="privateScope" class="batch-note is-warning">
            本次把触发范围改成「仅私聊」，群号会被一并清空 —— 私聊用不上群号。
          </div>
        </el-form-item>
      </el-form>

      <div class="batch-note">改完只会重建一次缓存，不会出现"改到一半被 bot 读到"的中间态。</div>

      <span slot="footer">
        <el-button size="small" @click="visible = false">取消</el-button>
        <el-button size="small" type="primary" :loading="submitLoading" :disabled="!dirty" @click="submit">
          确定修改
        </el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import GroupSelect from "@/components/select/group-select.vue";
import { batchUpdate } from "@/api/custom-reply-group";
import {
  BATCH_AT_BOT_OPTIONS,
  BATCH_MESSAGE_TYPE_OPTIONS,
  BATCH_STATUS_OPTIONS,
  groupStatusOf,
  mixedReasonsOf
} from "@/util/custom-reply-group";

export default {
  name: "CustomReplyGroupBatchDialog",
  components: {
    GroupSelect
  },
  data() {
    return {
      visible: false,
      submitLoading: false,
      regexList: [],
      // 单选一组时把现状带上，多选时不显示（各组情况可能不一样）
      group: null,
      rows: [],
      // form.groupIds 是模式（'' 不修改 / all 不限群 / custom 指定群），真正的群号放这里
      groupList: [],
      messageTypeOptions: BATCH_MESSAGE_TYPE_OPTIONS,
      atBotOptions: BATCH_AT_BOT_OPTIONS,
      statusOptions: BATCH_STATUS_OPTIONS,
      form: this.emptyForm()
    };
  },
  computed: {
    dirty() {
      return this.form.messageType !== '' || this.form.atBotMode !== ''
        || this.form.deleted !== '' || this.form.groupIds !== '';
    },
    // 仅私聊下群号没有意义，后端会清空，界面上也不让选
    privateScope() {
      return this.form.messageType === 'private';
    },
    currentText() {
      if (this.regexList.length !== 1) {
        return '';
      }
      if (this.rows.length) {
        const enabled = this.rows.filter(row => row.deleted !== 1).length;
        const parts = [`共 ${this.rows.length} 条 · 启用 ${enabled}`].concat(mixedReasonsOf(this.rows));
        // 组内群号一致时把"限定哪几个群"直接写出来，否则只有混合时才提（上面那步会出现）
        const groupIds = Array.from(new Set(this.rows.map(row => row.groupIds || '')));
        if (groupIds.length === 1 && groupIds[0]) {
          parts.push('限定群 ' + groupIds[0]);
        }
        return parts.join(' · ');
      }
      if (!this.group) {
        return '';
      }
      const status = groupStatusOf(this.group);
      return `${this.group.replyCount} 条 · ${status === 'all_off' ? '全部禁用' : (status === 'all_on' ? '全部启用' : '部分启用')}`
        + (this.group.mixed ? ' · 配置混合' : '');
    }
  },
  methods: {
    emptyForm() {
      return { messageType: '', atBotMode: '', deleted: '', groupIds: '' };
    },
    /**
     * @param regexList 要修改的正则
     * @param group 可选，单选时的分组对象
     * @param rows 可选，单选时该组明细，用来显示"必须@ 4 / 不要求@ 2"这种现状
     */
    open(regexList, group, rows) {
      this.regexList = (regexList || []).slice();
      this.group = group || null;
      this.rows = (rows || []).slice();
      this.groupList = [];
      this.form = this.emptyForm();
      this.visible = true;
    },
    reset() {
      this.regexList = [];
      this.group = null;
      this.rows = [];
      this.groupList = [];
      this.form = this.emptyForm();
    },
    /**
     * 改成仅私聊时群号无意义，直接清掉选择，避免"选了群却不会生效"
     */
    onMessageTypeChange(value) {
      if (value === 'private') {
        this.form.groupIds = '';
        this.groupList = [];
      }
    },
    submit() {
      if (!this.dirty) {
        return this.$message.warning('请至少选择一项要修改的内容');
      }
      if (this.form.groupIds === 'custom' && !this.groupList.length) {
        return this.$message.warning('还没有选择群；要取消群号限制请选「不限群」');
      }
      const payload = { regexList: this.regexList.slice() };
      if (this.form.messageType !== '') {
        payload.messageType = this.form.messageType;
      }
      if (this.form.atBotMode !== '') {
        payload.atBotMode = this.form.atBotMode;
      }
      if (this.form.deleted !== '') {
        payload.deleted = this.form.deleted;
      }
      if (this.form.groupIds !== '') {
        // "all" = 清空成不限群，"custom" = 选中的群号
        payload.groupIds = this.form.groupIds === 'custom' ? this.groupList.join(',') : 'all';
      }
      this.submitLoading = true;
      batchUpdate(payload).then(({ data: { code, message, data } }) => {
        if (code !== 200) {
          return this.$message.error(message);
        }
        const count = typeof data === 'number' ? data : '';
        this.$message.success(message || `修改完成${count ? '，共影响 ' + count + ' 条' : ''}`);
        this.visible = false;
        this.$emit('submitted');
      }).catch(e => {
        this.$message.error(e.message);
      }).finally(() => {
        this.submitLoading = false;
      });
    }
  }
};
</script>

<style lang="scss" scoped>
#CustomReplyBatchDialog{
  .batch-tip{
    font-size: 12px;
    color: #606266;
    line-height: 1.7;
    padding: 8px 10px;
    background: #f4f8ff;
    border-radius: 3px;
    margin-bottom: 12px;

    b{ color: #303133; }
  }
  .batch-current{
    font-size: 12px;
    color: #909399;
    line-height: 1.7;
    margin-bottom: 12px;
    word-break: break-all;
  }
  .batch-note{
    font-size: 12px;
    color: #909399;
    line-height: 1.7;

    &.is-warning{
      color: #E6A23C;
    }
  }
  .batch-groups{
    margin-top: 6px;
  }
  ::v-deep .el-radio{
    margin-right: 14px;
  }
}
</style>
