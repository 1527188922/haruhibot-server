<template>
  <div class="group-list">
    <div class="group-list__head">
      <span>共 <b>{{total}}</b> 个正则<em v-if="total > groups.length">（已加载 {{groups.length}}）</em></span>
      <!-- 排序就近放在列表头上：改变的是这一列的先后顺序，不是筛选条件 -->
      <el-select :value="orderBy" class="group-list__sort" size="mini" :disabled="loading"
                 @change="v => $emit('sort', v)">
        <el-option v-for="o in orderOptions" :key="o.value" :label="o.label" :value="o.value"></el-option>
      </el-select>
    </div>

    <div class="group-list__body" v-loading="loading">
      <div v-for="g in groups"
           :key="g.regex"
           class="group-item"
           :class="{'is-active': g.regex === currentRegex, 'is-off': statusOf(g) === 'all_off'}"
           @click="$emit('select', g.regex)">
        <el-checkbox class="group-item__check"
                     :value="selected.indexOf(g.regex) > -1"
                     @click.native.stop
                     @change="v => $emit('check', g.regex, v)"></el-checkbox>

        <div class="group-item__main">
          <div class="group-item__regex" :title="g.regex">{{g.regex}}</div>
          <div class="group-item__meta">
            <span class="group-item__status" :class="'is-' + statusOf(g)">{{statusText(g)}}</span>
            <span>启用 {{g.enabledCount}}/{{g.replyCount}}</span>
            <span v-if="g.mixed" class="group-item__flag">配置混合</span>
            <span v-if="g.hasGroupIds" class="group-item__flag">{{g.groupIdsMixed ? '群号混合' : '限定群号'}}</span>
          </div>
        </div>

        <span class="group-item__count" :title="g.replyCount + ' 条回复'">{{g.replyCount}}</span>
      </div>

      <div v-if="!loading && !groups.length" class="group-list__empty">
        <template v-if="total">
          没有匹配的正则
          <span>换个关键字，或清空筛选条件</span>
        </template>
        <template v-else>
          还没有自定义回复
          <span>用上方「新增正则」创建第一条</span>
        </template>
      </div>
    </div>

    <div class="group-list__foot">
      <el-button v-if="hasMore" type="text" size="small" :loading="loadingMore" @click="$emit('load-more')">
        加载更多（还有 {{total - groups.length}} 个）
      </el-button>
      <span v-else-if="groups.length" class="group-list__end">已全部加载</span>
    </div>
  </div>
</template>

<script>
import { GROUP_ORDER_OPTIONS, groupStatusOf, groupStatusLabel } from "@/util/custom-reply-group";

export default {
  name: "CustomReplyGroupList",
  props: {
    groups: { type: Array, default: () => [] },
    total: { type: Number, default: 0 },
    currentRegex: { type: String, default: '' },
    // 已勾选的正则（跨页保留）
    selected: { type: Array, default: () => [] },
    loading: { type: Boolean, default: false },
    loadingMore: { type: Boolean, default: false },
    hasMore: { type: Boolean, default: false },
    // 排序方式由父组件持有（它才负责重新请求），这里只负责展示与回传
    orderBy: { type: String, default: 'regex' }
  },
  data() {
    return {
      orderOptions: GROUP_ORDER_OPTIONS
    };
  },
  methods: {
    statusOf: groupStatusOf,
    statusText(group) {
      // 整组禁用最要紧，混合次之：一屏之内先告诉用户"这组会不会生效"
      const status = groupStatusOf(group);
      if (status === 'all_off') {
        return '整组禁用';
      }
      const base = groupStatusLabel(status);
      return group.mixed ? base + ' · 混合' : base;
    }
  }
};
</script>

<style lang="scss" scoped>
.group-list{
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 4px;
  overflow: hidden;

  &__head{
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    padding: 6px 10px;
    font-size: 12px;
    color: #909399;
    border-bottom: 1px solid #ebeef5;

    b{ color: #303133; font-weight: 500; }

    em{
      font-style: normal;
      color: #c0c4cc;
    }
  }

  &__sort{
    flex-shrink: 0;
    width: 96px;

    ::v-deep .el-input__inner{
      height: 24px;
      line-height: 24px;
      padding: 0 20px 0 6px;
      font-size: 12px;
    }
    ::v-deep .el-input__icon{
      line-height: 24px;
      width: 20px;
    }
  }

  &__body{
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    overflow-x: hidden;
  }

  &__empty{
    padding: 32px 12px;
    text-align: center;
    font-size: 13px;
    color: #909399;
    line-height: 1.8;

    span{
      display: block;
      font-size: 12px;
      color: #c0c4cc;
    }
  }

  &__foot{
    min-height: 34px;
    display: flex;
    align-items: center;
    justify-content: center;
    border-top: 1px solid #ebeef5;
  }

  &__end{
    font-size: 12px;
    color: #c0c4cc;
  }
}

.group-item{
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-bottom: 1px solid #f5f7fa;
  border-left: 3px solid transparent;
  cursor: pointer;
  transition: background-color .15s;

  &:hover{
    background: #f5f7fa;
  }

  &.is-active{
    background: #ecf5ff;
    border-left-color: #409EFF;

    .group-item__regex{
      color: #409EFF;
    }
  }

  &.is-off{
    opacity: .6;
  }

  &__check{
    flex-shrink: 0;
    margin-right: -2px;
  }

  &__main{
    flex: 1;
    min-width: 0;
  }

  &__regex{
    font-family: Consolas, Monaco, monospace;
    font-size: 13px;
    color: #303133;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__meta{
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
    margin-top: 2px;
    font-size: 11px;
    color: #909399;
  }

  &__status{
    &.is-all_on{ color: #67C23A; }
    &.is-partial{ color: #E6A23C; }
    &.is-all_off{ color: #F56C6C; }
  }

  &__flag{
    padding: 0 5px;
    line-height: 15px;
    border-radius: 2px;
    background: #f4f4f5;
    color: #909399;
  }

  &__count{
    flex-shrink: 0;
    min-width: 24px;
    height: 18px;
    padding: 0 6px;
    line-height: 18px;
    text-align: center;
    font-size: 11px;
    color: #606266;
    background: #f4f4f5;
    border-radius: 9px;
  }
}
</style>
