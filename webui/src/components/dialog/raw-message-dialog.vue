<template>
  <el-dialog :visible.sync="visible" :title="title" width="70%" custom-class="raw-message-dialog" @closed="handleClosed">
    <pre ref="detail" class="raw-message-detail">{{formattedContent}}</pre>
    <span slot="footer">
      <el-button type="primary" size="small" @click="visible = false">关闭</el-button>
    </span>
  </el-dialog>
</template>
<script>
export default {
  name:'RawMessageDialog',
  data(){
    return{
      visible:false,
      title:'原始报文',
      content:''
    }
  },
  computed:{
    // 交给模板插值渲染，Vue 自动转义，无需手动替换 html 字符
    formattedContent(){
      const raw = this.content
      if (raw === null || raw === undefined || raw === '') {
        return '无原始数据'
      }
      try {
        const json = typeof raw === 'string' ? JSON.parse(raw) : raw
        return JSON.stringify(json, null, 2)
      } catch (e) {
        return String(raw)
      }
    }
  },
  methods:{
    open(content, title = '原始报文'){
      this.content = content
      this.title = title
      this.visible = true
      document.addEventListener('keydown', this.handleSelectAll, true)
    },
    // 弹窗打开期间 ctrl+a 只选中报文内容，避免选中整页文字
    handleSelectAll(e){
      if (!(e.ctrlKey || e.metaKey) || (e.key || '').toLowerCase() !== 'a') {
        return
      }
      e.preventDefault()
      const el = this.$refs.detail
      const selection = window.getSelection()
      if (!el || !selection) {
        return
      }
      const range = document.createRange()
      range.selectNodeContents(el)
      selection.removeAllRanges()
      selection.addRange(range)
    },
    handleClosed(){
      this.content = ''
      this.title = '原始报文'
      document.removeEventListener('keydown', this.handleSelectAll, true)
    }
  },
  beforeDestroy(){
    document.removeEventListener('keydown', this.handleSelectAll, true)
  }
}
</script>
