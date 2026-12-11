<template>
  <div class="detail">
    <div v-if="!regex" class="detail__placeholder">
      <i class="el-icon-chat-line-square"></i>
      <p>选择左侧任意正则<br>查看它的全部回复</p>
    </div>

    <template v-else>
      <div class="detail__head">
        <div class="detail__title">
          <span class="detail__regex" :title="regex">{{regex}}</span>
          <el-button type="text" class="detail__copy" icon="el-icon-document-copy"
                     title="复制正则表达式" @click="copyRegex"></el-button>
        </div>
        <div class="detail__actions">
          <el-button size="mini" plain @click="$emit('batch', regex)">整组修改</el-button>
          <el-button size="mini" plain @click="$emit('toggle-group', regex, allDisabled ? 0 : 1)">
            {{ allDisabled ? '启用整组' : '禁用整组' }}
          </el-button>
          <el-button size="mini" type="danger" plain @click="$emit('delete-group', regex)">删除整组</el-button>
        </div>
      </div>

      <div class="detail__summary">
        <span>共 <b>{{rows.length}}</b> 条</span>
        <span>启用 {{enabledCount}}</span>
        <span>禁用 {{rows.length - enabledCount}}</span>
        <span v-for="(chip, index) in chips" :key="index">{{chip}}</span>
      </div>

      <div v-for="(reason, index) in mixedReasons" :key="'mix' + index" class="detail__banner is-warning">
        <i class="el-icon-warning-outline"></i>
        <span>{{reason}}</span>
      </div>
      <div v-if="allDisabled" class="detail__banner is-danger">
        <i class="el-icon-remove-outline"></i>
        <span>整组禁用：bot 不会匹配这组，数据仍在，可随时启用</span>
      </div>
      <div v-if="detail.truncated" class="detail__banner is-warning">
        <i class="el-icon-warning-outline"></i>
        <span>仅显示前 {{rows.length}} 条，剩余 {{detail.total - rows.length}} 条未加载</span>
      </div>

      <div class="detail__rows" v-loading="loading">
        <div v-for="row in rows"
             :key="row.id"
             class="reply-row"
             :class="{'is-off': row.deleted === 1}">
          <span class="reply-row__id">#{{row.id}}</span>
          <el-tag size="mini" effect="plain" :type="cqTypeTagType(rowType(row))">{{cqTypeLabel(rowType(row))}}</el-tag>

          <div class="reply-row__content">
            <span v-if="rowType(row) === 'text'" class="reply-row__text" :title="row.reply">{{row.reply}}</span>
            <template v-else>
              <el-image v-if="thumbUrl(row)" :src="thumbUrl(row)" fit="cover"
                        class="reply-row__thumb" :preview-src-list="[thumbUrl(row)]"></el-image>
              <i v-else class="reply-row__icon" :class="typeIcon(row)"></i>
              <span class="reply-row__file" :title="rowFileLabel(row)">{{rowFileLabel(row)}}</span>
            </template>
          </div>

          <span class="reply-row__scope"
                :title="row.groupIds ? '限定群：' + row.groupIds : rowScopeText(row)">{{rowScopeText(row)}}</span>

          <!-- 值就是库里的 deleted：0 启用 / 1 禁用，所以 active-value 是 0 -->
          <el-switch :value="row.deleted" :active-value="0" :inactive-value="1"
                     :disabled="!!row.switchLoading"
                     @change="v => $emit('toggle-row', row, v)"></el-switch>

          <div class="reply-row__ops">
            <el-button type="text" size="mini" @click="$emit('edit', row)">编辑</el-button>
            <el-button type="text" size="mini" @click="$emit('copy', row)">复制</el-button>
            <el-button type="text" size="mini" class="is-danger" @click="$emit('remove', row)">删除</el-button>
          </div>
        </div>

        <div v-if="!loading && !rows.length" class="detail__empty">
          该正则下还没有回复
        </div>
      </div>

      <div class="detail__foot">
        <el-button size="small" plain icon="el-icon-plus" @click="$emit('add', regex)">添加回复到该组</el-button>
      </div>
    </template>
  </div>
</template>

<script>
import { replyPreviewUrl } from "@/util/custom-reply";
import {
  atBotShortLabel,
  cqTypeLabel,
  cqTypeTagType,
  messageTypeLabel,
  mixedReasonsOf,
  rowFileLabel,
  rowScopeText,
  rowType,
  typeIcon
} from "@/util/custom-reply-group";

export default {
  name: "CustomReplyGroupDetail",
  props: {
    regex: { type: String, default: '' },
    detail: {
      type: Object,
      default: () => ({ regex: '', total: 0, truncated: false, records: [] })
    },
    loading: { type: Boolean, default: false }
  },
  computed: {
    rows() {
      return this.detail.records || [];
    },
    enabledCount() {
      return this.rows.filter(row => row.deleted !== 1).length;
    },
    allDisabled() {
      return this.rows.length > 0 && this.enabledCount === 0;
    },
    mixedReasons() {
      return mixedReasonsOf(this.rows);
    },
    /**
     * 组头部的属性摘要：取值唯一时直接显示，多值时提示"混合"
     */
    chips() {
      const chips = [];
      const types = Array.from(new Set(this.rows.map(row => rowType(row))));
      chips.push(types.length > 1 ? '类型混合' : cqTypeLabel(types[0] || 'text'));

      const scopes = Array.from(new Set(this.rows.map(row => row.messageType || '')));
      chips.push(scopes.length > 1 ? '范围混合' : messageTypeLabel(scopes[0] || ''));

      const atModes = Array.from(new Set(this.rows.map(row => row.atBotMode || 'required')));
      chips.push(atModes.length > 1 ? '@要求混合' : atBotShortLabel(atModes[0] || 'required'));

      const limited = this.rows.filter(row => !!row.groupIds).length;
      if (limited && limited < this.rows.length) {
        chips.push('群号混合');
      } else if (limited) {
        chips.push('限定群号');
      }
      return chips;
    }
  },
  methods: {
    cqTypeLabel,
    cqTypeTagType,
    rowFileLabel,
    rowScopeText,
    rowType,
    typeIcon,
    thumbUrl(row) {
      if (rowType(row) !== 'image') {
        return '';
      }
      return replyPreviewUrl(row) || row.url || '';
    },
    copyRegex() {
      const text = this.regex;
      const input = document.createElement('textarea');
      input.value = text;
      input.setAttribute('readonly', 'readonly');
      input.style.position = 'fixed';
      input.style.top = '-1000px';
      document.body.appendChild(input);
      input.select();
      let ok = false;
      try {
        ok = document.execCommand('copy');
      } catch (e) {
        ok = false;
      }
      document.body.removeChild(input);
      if (ok) {
        this.$message.success('正则已复制');
      } else {
        this.$message.warning('复制失败，请手动选中复制');
      }
    }
  }
};
</script>

<style lang="scss" scoped>
.detail{
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 4px;
  overflow: hidden;

  &__placeholder{
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    color: #909399;

    i{
      font-size: 34px;
      margin-bottom: 10px;
      color: #dcdfe6;
    }
    p{
      margin: 0;
      font-size: 13px;
      line-height: 1.9;
      text-align: center;
    }
  }

  &__head{
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 12px;
    padding: 10px 12px 8px;
  }

  &__title{
    display: flex;
    align-items: center;
    gap: 4px;
    min-width: 0;
  }

  &__regex{
    font-family: Consolas, Monaco, monospace;
    font-size: 15px;
    color: #303133;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__copy{
    flex-shrink: 0;
    padding: 4px;
    color: #909399;
  }

  &__actions{
    flex-shrink: 0;
    display: flex;
    gap: 6px;
    flex-wrap: wrap;
    justify-content: flex-end;

    ::v-deep .el-button + .el-button{
      margin-left: 0;
    }
  }

  &__summary{
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px 10px;
    padding: 0 12px 8px;
    font-size: 12px;
    color: #909399;

    b{ color: #303133; font-weight: 500; }
  }

  &__banner{
    display: flex;
    align-items: flex-start;
    gap: 5px;
    margin: 0 12px 6px;
    padding: 5px 8px;
    font-size: 12px;
    line-height: 1.6;
    border-radius: 3px;

    i{ margin-top: 2px; flex-shrink: 0; }

    &.is-warning{
      color: #b88230;
      background: #fdf6ec;
    }
    &.is-danger{
      color: #c45656;
      background: #fef0f0;
    }
  }

  &__rows{
    flex: 1;
    min-height: 120px;
    overflow-y: auto;
    border-top: 1px solid #ebeef5;
  }

  &__empty{
    padding: 40px 12px;
    text-align: center;
    font-size: 13px;
    color: #909399;
  }

  &__foot{
    padding: 8px 12px;
    border-top: 1px solid #ebeef5;
    background: #fafafa;
  }
}

.reply-row{
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  border-bottom: 1px solid #f5f7fa;
  font-size: 13px;

  &:hover{
    background: #f5f7fa;
  }

  &.is-off{
    background: #fafbfc;

    .reply-row__content,
    .reply-row__scope{
      color: #a8abb2;
    }
  }

  &__id{
    flex-shrink: 0;
    width: 44px;
    font-size: 11px;
    color: #c0c4cc;
    font-family: Consolas, Monaco, monospace;
  }

  &__content{
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
    gap: 6px;
    color: #303133;
  }

  &__text{
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__thumb{
    width: 30px;
    height: 30px;
    border-radius: 3px;
    border: 1px solid #ebeef5;
    flex-shrink: 0;
  }

  &__icon{
    flex-shrink: 0;
    color: #909399;
  }

  &__file{
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__scope{
    flex-shrink: 0;
    max-width: 150px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: 12px;
    color: #909399;
  }

  &__ops{
    flex-shrink: 0;
    display: flex;
    align-items: center;

    ::v-deep .el-button + .el-button{
      margin-left: 2px;
    }
    ::v-deep .el-button--text{
      padding: 2px 3px;
    }
    .is-danger{
      color: #F56C6C;
    }
  }
}

@media (max-width: 992px){
  .reply-row__scope{
    display: none;
  }
}
</style>
