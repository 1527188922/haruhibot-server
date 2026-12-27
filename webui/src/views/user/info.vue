<template>
  <div class="user-info">
    <el-row :span="24">
      <el-col :span="8">
        <basic-container>
          <div class="user-info__content">
            <img class="user-info__img"
                 :src="form.img"
                 alt="" />
            <p class="user-info__name">{{form.name}}</p>
            <router-link class="user-info__setting"
                         :to="{path:'/info/setting'}">个人设置</router-link>
            <p class="user-info__desc">{{form.ms}}</p>
            <div class="user-info__detail-desc">
              <p><i class="el-icon-message"></i><span>{{form.yx}}</span></p>
              <p><i class="el-icon-postcard"></i><span>{{form.gs}} · {{form.bm}} · {{form.zw}}</span></p>
              <p><i class="el-icon-location-information"></i><span>{{form.dz}}</span></p>
            </div>
            <div class="user-info__divider"></div>
            <h4>标签</h4>
            <div class="user-info__tags">
              <el-tag effect="plain"
                      v-for="(tag,index) in tags"
                      :key="index">
                {{tag}}
              </el-tag>
            </div>
          </div>
        </basic-container>
      </el-col>
      <el-col :span="16">
        <basic-container>
          <el-form :model="form"
                   label-width="90px"
                   size="small">
            <el-tabs v-model="activeTab">
              <el-tab-pane label="个人信息" name="info">
                <el-form-item label="头像">
                  <el-upload class="avatar-uploader"
                             action=""
                             accept="image/*"
                             :auto-upload="false"
                             :show-file-list="false"
                             :on-change="handleAvatarChange">
                    <img v-if="form.img"
                         :src="form.img"
                         class="avatar-uploader__img"
                         alt="">
                    <i v-else class="el-icon-plus avatar-uploader__icon"></i>
                  </el-upload>
                  <div class="el-upload__tip">只能上传jpg/png用户头像，且不超过500kb</div>
                </el-form-item>
                <el-form-item label="姓名">
                  <el-input v-model="form.name" class="form-input"></el-input>
                </el-form-item>
                <el-form-item label="邮箱">
                  <el-input v-model="form.yx" class="form-input"></el-input>
                </el-form-item>
                <el-form-item label="描述">
                  <el-input type="textarea"
                            :rows="2"
                            v-model="form.ms"></el-input>
                </el-form-item>
                <el-row :gutter="12">
                  <el-col :span="8">
                    <el-form-item label="公司">
                      <el-input v-model="form.gs"></el-input>
                    </el-form-item>
                  </el-col>
                  <el-col :span="8">
                    <el-form-item label="部门">
                      <el-input v-model="form.bm"></el-input>
                    </el-form-item>
                  </el-col>
                  <el-col :span="8">
                    <el-form-item label="职位">
                      <el-input v-model="form.zw"></el-input>
                    </el-form-item>
                  </el-col>
                </el-row>
                <el-form-item label="地址">
                  <el-input v-model="form.dz"></el-input>
                </el-form-item>
                <el-form-item label="标签">
                  <el-select v-model="form.bq"
                             multiple
                             placeholder="请选择"
                             style="width: 100%">
                    <el-option v-for="item in tagOptions"
                               :key="item.value"
                               :label="item.label"
                               :value="item.value"></el-option>
                  </el-select>
                </el-form-item>
              </el-tab-pane>
              <el-tab-pane label="修改密码" name="password">
                <el-form-item label="原密码">
                  <el-input type="password"
                            show-password
                            class="form-input"
                            v-model="form.oldpassword"></el-input>
                </el-form-item>
                <el-form-item label="新密码">
                  <el-input type="password"
                            show-password
                            class="form-input"
                            v-model="form.newpassword"></el-input>
                </el-form-item>
                <el-form-item label="确认密码">
                  <el-input type="password"
                            show-password
                            class="form-input"
                            v-model="form.newpasswords"></el-input>
                </el-form-item>
              </el-tab-pane>
            </el-tabs>
            <el-form-item>
              <el-button type="primary" @click="handleSubmit">提交</el-button>
              <el-button @click="handleReset">清空</el-button>
            </el-form-item>
          </el-form>
        </basic-container>
      </el-col>
    </el-row>

  </div>
</template>

<script>
const defaultForm = () => ({
  img: 'https://q2.qlogo.cn/headimg_dl?dst_uin=1527188922&spec=100',
  username: "smallwei",
  name: "smallwei",
  ms: "保护头发，人人有责",
  yx: "1634566606@qq.com",
  gs: '某某公司',
  bm: '某某部门',
  zw: '前端开发工程师',
  dz: '内蒙古',
  bq: [1, 2, 3, 4],
  oldpassword: '',
  newpassword: '',
  newpasswords: ''
})
export default {
  data () {
    return {
      activeTab: 'info',
      tags: [
        ' 善解人意',
        '开朗乐观',
        '真诚热情',
        '心地善良',
        '谦恭有礼',
        '彬彬有礼',
        '虚怀若谷',
        '严于律己',
        '雍容大度',
        '热情洋溢',
        '从容自若',
        '诚挚',
        '温厚',
        '谦让',
        '勤恳',
        '耿直'
      ],
      tagOptions: [
        { label: '善解人意', value: 1 },
        { label: '开朗乐观', value: 2 },
        { label: '真诚热情', value: 3 },
        { label: '心地善良', value: 4 },
        { label: '谦恭有礼', value: 5 },
        { label: '彬彬有礼', value: 6 }
      ],
      form: defaultForm()
    };
  },
  methods: {
    handleAvatarChange (file) {
      const raw = file && file.raw
      if (!raw) return
      if (raw.size / 1024 > 500) {
        this.$message.warning('头像大小不能超过 500kb')
        return
      }
      const reader = new FileReader()
      reader.onload = e => {
        this.form.img = e.target.result
      }
      reader.readAsDataURL(raw)
    },
    handleSubmit () {
      this.$message.success('保存成功')
    },
    handleReset () {
      this.form = defaultForm()
    }
  }
};
</script>

<style lang="scss">
.user-info {
  .avue-tabs {
    padding: 0 10px;
  }
  .el-tabs__content {
    padding: 20px 0;
  }
  &__img {
    display: block;
    margin: 0 auto;
    border-radius: 100%;
    width: 100px;
    height: 100px;
  }
  &__name {
    text-align: center;
    font-size: 20px;
    line-height: 28px;
    font-weight: 500;
    color: rgba(0, 0, 0, 0.85);
    margin-bottom: 0;
    margin-top: 10px;
  }
  &__setting {
    margin-bottom: 12px;
    display: block;
    font-size: 12px;
    color: #409eff;
    text-align: center;
  }
  &__desc {
    text-align: center;
    width: 200px;
    margin: 0 auto;
  }
  &__detail-desc {
    margin-top: 50px;
    font-size: 14px;
    p {
      margin-bottom: 10px;
    }
    span {
      margin-left: 10px;
    }
  }
  &__divider {
    border-top: 1px dashed #e8e8e8;
    display: block;
    height: 0;
    width: 100%;
    margin: 24px 0;
    clear: both;
  }
  &__tags {
    .el-tag {
      margin: 0 5px 5px 0;
    }
  }
  .avatar-uploader {
    &__img,
    &__icon {
      display: block;
      width: 100px;
      height: 100px;
      border-radius: 6px;
    }
    &__img {
      object-fit: cover;
    }
    &__icon {
      line-height: 100px;
      text-align: center;
      font-size: 28px;
      color: #8c939d;
      border: 1px dashed #d9d9d9;
      box-sizing: border-box;
    }
  }
}
</style>
