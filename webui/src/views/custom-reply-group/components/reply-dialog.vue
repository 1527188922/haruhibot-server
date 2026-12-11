<template>
  <div id="CustomReplyGroupReplyDialog">
    <el-dialog :visible.sync="visible" :title="title" :width="isMobileView ? '92%' : '640px'"
               :dialog-drag-enabled="!isMobileView" :close-on-click-modal="false"
               @closed="dialogClosed">
      <el-form :model="formData" :label-position="isMobileView ? 'top' : 'right'" ref="editForm"
               label-width="100px" size="small">

        <el-form-item label="正则表达式" prop="regex" :error="regexError">
          <el-input v-model.trim="formData.regex" maxlength="500" :disabled="regexReadonly"
                    @blur="normalizeRegex"
                    placeholder="与消息文本完全匹配，例如：^(你好|hi)$"></el-input>
          <div class="form-tip">
            <template v-if="regexReadonly">
              从左侧分组进来时正则固定；想配一个新的正则请用顶部「新增正则」。
            </template>
            <template v-else>
              整条文本要整体匹配（等价后端的 matches），想"包含关键字"请写成 .*关键字.*；
              同一个正则配多条数据时，命中后随机取一条发送。
            </template>
          </div>
          <div class="form-tip">
            匹配前消息会统一转成小写，所以正则保存时也会自动转小写（大写字母永远匹配不到）。
          </div>
          <div v-if="regexMoved" class="form-tip is-warning">
            修改后会从原分组移出，归到「{{formData.regex}}」这个分组下。
          </div>
        </el-form-item>

        <el-form-item label="匹配测试">
          <div class="regex-test">
            <el-input v-model="testText" placeholder="输入一条群里可能出现的消息" clearable></el-input>
            <el-tag :type="testResult.type" size="small" effect="plain">{{testResult.label}}</el-tag>
          </div>
        </el-form-item>

        <el-form-item label="消息类型" prop="cqType">
          <el-radio-group v-model="formData.cqType" @change="onCqTypeChange">
            <el-radio-button v-for="o in cqTypeOptions" :key="o.value" :label="o.value">{{o.label}}</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item v-if="isText" label="回复内容" prop="reply">
          <el-input type="textarea" v-model="formData.reply" :autosize="{minRows: 4}" maxlength="5000"
                    show-word-limit placeholder="机器人要发送的文本"></el-input>
        </el-form-item>

        <template v-else>
          <el-form-item label="媒体文件">
            <el-upload ref="upload" class="reply-upload" action="#" drag
                       :auto-upload="false" :limit="1" :show-file-list="false"
                       :accept="acceptAttr" :on-change="onFileChange" :on-exceed="onFileExceed">
              <i class="el-icon-upload"></i>
              <div class="el-upload__text">拖拽文件到此处，或 <em>点击选择</em></div>
              <div class="el-upload__tip" slot="tip">支持 {{acceptLabel}}，保存时上传</div>
            </el-upload>

            <div v-if="fileLabel" class="file-preview">
              <img v-if="showThumb" :src="previewUrl" class="file-preview__thumb" alt=""
                   @error="previewFailed = true"/>
              <i v-else class="file-preview__icon" :class="fileIcon"></i>
              <div class="file-preview__meta">
                <div class="file-preview__name">{{fileLabel}}</div>
                <div class="file-preview__hint">{{fileHint}}</div>
              </div>
              <el-button type="text" size="small" class="file-preview__remove" @click="clearFile">移除</el-button>
            </div>
          </el-form-item>

          <el-form-item label="文件URL" prop="url">
            <el-input v-model.trim="formData.url" maxlength="500" :disabled="!!uploadFile"
                      placeholder="http(s)://...（上传了文件就不用填）"></el-input>
            <div class="form-tip">上传文件和 URL 二选一；都填时以上传的文件为准。</div>
          </el-form-item>

          <el-collapse v-model="advancedOpen" class="advanced-box">
            <el-collapse-item title="高级：手动指定本地相对路径" name="path">
              <el-input v-model.trim="formData.relativePath" maxlength="500"
                        placeholder="相对 customReply 目录，例如 hello.png"></el-input>
              <div class="form-tip">给已经手动放进 customReply 目录的文件用；重新选择上传会覆盖这里。</div>
            </el-collapse-item>
          </el-collapse>
        </template>

        <el-form-item label="触发范围" prop="messageType">
          <el-radio-group v-model="formData.messageType">
            <el-radio v-for="o in messageTypeOptions" :key="o.value" :label="o.value">{{o.label}}</el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item v-if="showGroupIds" label="指定群">
          <group-select v-model="groupList" multiple :limit="0" placeholder="为空=全部群"></group-select>
          <div class="form-tip">只在这些群里触发；留空表示所有群都生效（仅群聊有效）。</div>
        </el-form-item>

        <el-form-item label="@机器人要求" prop="atBotMode">
          <el-radio-group v-model="formData.atBotMode" class="at-mode-group">
            <el-radio v-for="o in atBotModeOptions" :key="o.value" :label="o.value">{{o.label}}</el-radio>
          </el-radio-group>
          <div class="form-tip form-tip--indent">{{atBotModeDesc}}</div>
        </el-form-item>
      </el-form>

      <span slot="footer">
        <el-button size="small" @click="visible = false">取消</el-button>
        <el-button size="small" type="primary" :loading="submitLoading" @click="submit">确定</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import GroupSelect from "@/components/select/group-select.vue";
import { add, update, loadUploadTypes } from "@/api/custom-reply-group";
import {
  AT_BOT_MODE_OPTIONS,
  MESSAGE_TYPE_OPTIONS,
  atBotModeDesc,
  buildCqTypeOptions,
  extensionsOf,
  fileBaseName,
  formatBytes,
  replyPreviewUrl,
  splitGroupIds,
  testRegex,
  validateRegex
} from "@/util/custom-reply";

export default {
  name: "CustomReplyReplyDialog",
  components: {
    GroupSelect
  },
  data() {
    return {
      visible: false,
      submitLoading: false,
      // add / edit / copy
      mode: 'add',
      // 从某个分组点进来时正则只读，避免"加着加着换了个组"
      regexReadonly: false,
      // 编辑前的正则，用来提示"改完会移出原分组"
      originalRegex: '',
      formData: this.emptyData(),
      testText: '',
      atBotModeOptions: AT_BOT_MODE_OPTIONS,
      messageTypeOptions: MESSAGE_TYPE_OPTIONS,
      uploadTypes: [],
      uploadFile: null,
      localPreviewUrl: '',
      previewFailed: false,
      advancedOpen: []
    };
  },
  computed: {
    title() {
      if (this.mode === 'add') {
        return '新增回复';
      }
      return this.mode === 'copy' ? '复制新增（另存为一条新回复）' : '修改回复';
    },
    isText() {
      return !this.formData.cqType || this.formData.cqType === 'text';
    },
    cqTypeOptions() {
      return buildCqTypeOptions(this.uploadTypes);
    },
    regexError() {
      const regex = (this.formData.regex || '').trim();
      return regex ? validateRegex(regex) : '';
    },
    regexMoved() {
      const regex = (this.formData.regex || '').trim();
      return this.mode === 'edit' && !!this.originalRegex && regex !== this.originalRegex;
    },
    testResult() {
      if (!this.testText) {
        return { type: 'info', label: '待测试' };
      }
      if (!this.formData.regex) {
        return { type: 'info', label: '先填正则' };
      }
      if (this.regexError) {
        return { type: 'danger', label: '正则不合法' };
      }
      // 和 handler 一致：消息先 trim + 转小写再 matches
      return testRegex(this.formData.regex, this.testText.trim().toLowerCase())
        ? { type: 'success', label: '匹配，会触发' }
        : { type: 'info', label: '不匹配' };
    },
    showGroupIds() {
      return this.formData.messageType !== 'private';
    },
    atBotModeDesc() {
      return atBotModeDesc(this.formData.atBotMode);
    },
    groupList: {
      get() {
        return splitGroupIds(this.formData.groupIds);
      },
      set(v) {
        this.formData.groupIds = (v || []).join(',');
      }
    },
    allowedExtensions() {
      return extensionsOf(this.uploadTypes, this.formData.cqType);
    },
    acceptAttr() {
      return this.allowedExtensions.map(v => '.' + v).join(',');
    },
    acceptLabel() {
      return this.allowedExtensions.length ? this.allowedExtensions.join('/') : '常见图片/音频/视频格式';
    },
    fileIcon() {
      const option = this.cqTypeOptions.find(o => o.value === this.formData.cqType);
      return (option && option.icon) || 'el-icon-document';
    },
    previewUrl() {
      if (this.uploadFile) {
        return this.localPreviewUrl;
      }
      return replyPreviewUrl(this.formData);
    },
    showThumb() {
      return this.formData.cqType === 'image' && !this.previewFailed && !!this.previewUrl;
    },
    fileLabel() {
      if (this.uploadFile) {
        return this.uploadFile.name + '（' + formatBytes(this.uploadFile.size) + '）';
      }
      return this.formData.relativePath ? fileBaseName(this.formData.relativePath) : '';
    },
    fileHint() {
      if (this.uploadFile) {
        return '待上传，保存后替换原文件';
      }
      return this.formData.relativePath ? '当前使用本地文件' : '';
    }
  },
  beforeDestroy() {
    this.releaseLocalPreview();
  },
  methods: {
    emptyData() {
      return {
        id: null,
        regex: '',
        cqType: 'text',
        reply: '',
        relativePath: '',
        url: '',
        groupIds: '',
        messageType: '',
        atBotMode: 'required'
      };
    },
    /**
     * @param row 不传=新增；传了=修改；isCopy=true 时以该行为模板另开一条
     * @param presetRegex 新增时预填并锁定正则（从"添加回复到该组"进来）
     */
    open(row, isCopy, presetRegex) {
      this.mode = !row ? 'add' : (isCopy ? 'copy' : 'edit');
      this.originalRegex = row ? (row.regex || '') : '';
      this.regexReadonly = !row && !!presetRegex;
      this.testText = '';
      this.advancedOpen = [];
      this.previewFailed = false;
      this.resetUploadFile();

      let data = row ? this.fromRow(row) : this.emptyData();
      if (isCopy) {
        data.id = null;
      }
      if (presetRegex) {
        data.regex = presetRegex;
      }
      this.formData = data;
      this.visible = true;

      loadUploadTypes().then(types => {
        this.uploadTypes = types;
      });
    },
    fromRow(row) {
      const text = !row.cqType || row.cqType === 'text';
      return {
        id: row.id,
        regex: row.regex || '',
        cqType: row.cqType || 'text',
        reply: text ? (row.reply || '') : '',
        relativePath: row.relativePath || '',
        url: row.url || '',
        groupIds: row.groupIds || '',
        messageType: row.messageType || '',
        atBotMode: row.atBotMode || 'required'
      };
    },
    /**
     * 正则统一小写：handler 匹配前会把消息转小写，大写字母永远命中不了，
     * 这里在失焦时就转掉，省得保存后列表里"看起来变了"
     */
    normalizeRegex() {
      if (this.formData.regex) {
        this.formData.regex = this.formData.regex.toLowerCase();
      }
    },
    onCqTypeChange(value) {
      // 文本与文件字段互斥，切换时清掉另一半，避免保存时被静默丢弃
      this.previewFailed = false;
      this.resetUploadFile();
      if (value === 'text') {
        this.formData.relativePath = '';
        this.formData.url = '';
      } else {
        this.formData.reply = '';
        // 扩展名白名单随类型变化，原来的本地文件不能继续用
        this.formData.relativePath = '';
      }
    },
    onFileChange(file) {
      this.handlePickedFile(file && (file.raw || file));
    },
    onFileExceed(files) {
      const picked = files && files[0];
      if (!picked) {
        return;
      }
      if (this.$refs.upload) {
        this.$refs.upload.clearFiles();
      }
      this.handlePickedFile(picked);
    },
    handlePickedFile(raw) {
      if (!raw) {
        return;
      }
      const extension = (raw.name.split('.').pop() || '').toLowerCase();
      const allowed = this.allowedExtensions;
      if (allowed.length && !allowed.includes(extension)) {
        this.$message.error(this.acceptLabel + ' 以外的格式不支持');
        this.clearFile();
        return;
      }
      this.releaseLocalPreview();
      this.uploadFile = raw;
      this.previewFailed = false;
      if (this.formData.cqType === 'image') {
        this.localPreviewUrl = window.URL.createObjectURL(raw);
      }
    },
    clearFile() {
      this.resetUploadFile();
      this.formData.relativePath = '';
      this.previewFailed = false;
    },
    resetUploadFile() {
      this.releaseLocalPreview();
      this.uploadFile = null;
      if (this.$refs.upload) {
        this.$refs.upload.clearFiles();
      }
    },
    releaseLocalPreview() {
      if (this.localPreviewUrl) {
        window.URL.revokeObjectURL(this.localPreviewUrl);
        this.localPreviewUrl = '';
      }
    },
    submit() {
      // 先转小写再校验，保证"校验的就是要保存的"
      this.normalizeRegex();
      const error = this.validate();
      if (error) {
        return this.$message.error(error);
      }
      const form = this.buildFormData();
      this.$confirm('保存后会立即刷新内存缓存并生效，确认提交？', '提示', {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning'
      }).then(() => {
        const fun = this.mode === 'edit' ? update : add;
        this.submitLoading = true;
        fun(form).then(({ data: { code, message } }) => {
          if (code !== 200) {
            return this.$message.error(message);
          }
          this.$message.success(message);
          this.visible = false;
          // 把正则回传（已转小写），父组件可以直接跳到这个分组
          this.$emit('saved', (this.formData.regex || '').trim().toLowerCase());
        }).catch(e => {
          this.$message.error(e.message);
        }).finally(() => {
          this.submitLoading = false;
        });
      }).catch(() => {
      });
    },
    buildFormData() {
      const isText = this.isText;
      const form = new FormData();
      const append = (key, value) => {
        if (value !== null && value !== undefined && value !== '') {
          form.append(key, value);
        }
      };
      append('id', this.formData.id);
      append('regex', (this.formData.regex || '').trim().toLowerCase());
      append('cqType', isText ? 'text' : this.formData.cqType);
      if (isText) {
        append('reply', this.formData.reply);
      } else {
        append('relativePath', (this.formData.relativePath || '').trim());
        append('url', (this.formData.url || '').trim());
        if (this.uploadFile) {
          form.append('file', this.uploadFile, this.uploadFile.name);
        }
      }
      append('messageType', this.formData.messageType);
      // 仅私聊时不需要群号，留空让后端清掉
      append('groupIds', this.formData.messageType === 'private' ? '' : this.formData.groupIds);
      append('atBotMode', this.formData.atBotMode || 'required');
      return form;
    },
    validate() {
      const regexError = validateRegex(this.formData.regex);
      if (regexError) {
        return regexError;
      }
      if (this.isText) {
        if (!this.formData.reply || !this.formData.reply.trim()) {
          return '文本类型的回复内容不能为空';
        }
        return '';
      }
      const hasSource = !!this.uploadFile
        || !!(this.formData.relativePath || '').trim()
        || !!(this.formData.url || '').trim();
      if (!hasSource) {
        return '请上传文件，或填写「文件URL」';
      }
      return '';
    },
    dialogClosed() {
      if (this.$refs.editForm) {
        this.$refs.editForm.resetFields();
      }
      this.mode = 'add';
      this.regexReadonly = false;
      this.originalRegex = '';
      this.testText = '';
      this.advancedOpen = [];
      this.resetUploadFile();
      this.formData = this.emptyData();
    }
  }
};
</script>

<style lang="scss" scoped>
#CustomReplyGroupReplyDialog{
  .form-tip{
    color: #909399;
    font-size: 12px;
    line-height: 18px;
    margin-top: 4px;

    &.is-warning{
      color: #E6A23C;
    }
  }
  .form-tip--indent{
    padding-left: 100px;
    margin-top: -6px;
  }
  .regex-test{
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .at-mode-group{
    line-height: 28px;
  }
  .reply-upload ::v-deep .el-upload-dragger{
    padding: 16px 10px;

    .el-icon-upload{
      margin: 0 0 6px;
      font-size: 32px;
      line-height: 36px;
    }
  }
  .reply-upload ::v-deep .el-upload__tip{
    margin-top: 2px;
    line-height: 16px;
  }
  .file-preview{
    display: flex;
    align-items: center;
    gap: 8px;
    margin-top: 8px;
    padding: 6px 8px;
    border: 1px solid #ebeef5;
    border-radius: 4px;
    background: #fafafa;
  }
  .file-preview__thumb{
    width: 40px;
    height: 40px;
    object-fit: cover;
    border-radius: 3px;
    flex-shrink: 0;
  }
  .file-preview__icon{
    font-size: 24px;
    color: #909399;
    flex-shrink: 0;
  }
  .file-preview__meta{
    flex: 1;
    min-width: 0;
  }
  .file-preview__name{
    font-size: 12px;
    color: #303133;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .file-preview__hint{
    font-size: 12px;
    color: #909399;
    line-height: 16px;
  }
  .advanced-box{
    margin: 0 0 18px 100px;

    ::v-deep .el-collapse-item__header,
    ::v-deep .el-collapse-item__wrap{
      background: transparent;
    }
    ::v-deep .el-collapse-item__header{
      font-size: 12px;
      color: #909399;
      height: 32px;
      line-height: 32px;
    }
  }
}
@media (max-width: 768px){
  #CustomReplyGroupReplyDialog .form-tip--indent{
    padding-left: 0;
  }
  #CustomReplyGroupReplyDialog .advanced-box{
    margin-left: 0;
  }
}
</style>
