<!-- 用户管理 · 集包账号视图：数据和保存都走 /ops/jibao-account，权限固定为集包管理 + 我的建议，不能删除。 -->
<template>
  <div>
    <div class="table-card">
      <div class="toolbar">
        <el-button type="primary" @click="openDialog()"><el-icon><Plus /></el-icon>新建集包账号</el-button>
        <span class="toolbar-tip">这里的账号登录后只能看到「集包管理」和「我的建议」，不能分配角色或其它权限，也不能删除。</span>
      </div>
      <el-table :data="list" v-loading="loading" border stripe empty-text="还没有仅集包权限的账号">
        <el-table-column type="index" label="序号" width="70" />
        <el-table-column prop="username" label="账号" min-width="120" />
        <el-table-column prop="nickname" label="姓名" min-width="120" />
        <el-table-column prop="phone" label="手机号" min-width="130" />
        <el-table-column prop="remark" label="备注" min-width="160" show-overflow-tooltip />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'danger'">{{ row.status === 1 ? '正常' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createTime" label="创建时间" width="170" />
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="dialog.visible" :title="form.id ? '编辑集包账号' : '新建集包账号'" width="min(520px, 96vw)" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
        <el-form-item label="账号" prop="username">
          <el-input v-model="form.username" :disabled="!!form.id" placeholder="登录用的账号，如 chuwei" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input v-model="form.password" type="password" show-password autocomplete="new-password"
                    :placeholder="form.id ? '留空则不修改密码' : '至少 6 位'" />
        </el-form-item>
        <el-form-item label="姓名" prop="nickname"><el-input v-model="form.nickname" /></el-form-item>
        <el-form-item label="手机号"><el-input v-model="form.phone" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" /></el-form-item>
        <el-form-item label="权限"><el-tag type="info">集包管理 + 我的建议（固定）</el-tag></el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="1">正常</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="submit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { jibaoAccountApi } from '@/api/system'

const loading = ref(false)
const list = ref([])
const formRef = ref()
const dialog = reactive({ visible: false, saving: false })
const empty = () => ({ id: null, username: '', password: '', nickname: '', phone: '', remark: '', status: 1 })
const form = reactive(empty())

const rules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  nickname: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
  password: [{
    trigger: 'blur',
    validator: (_rule, value, callback) => {
      if (!form.id && !value) return callback(new Error('请设置初始密码'))
      if (value && value.length < 6) return callback(new Error('密码至少 6 位'))
      callback()
    }
  }]
}

async function load() {
  loading.value = true
  try {
    list.value = await jibaoAccountApi.list()
  } finally {
    loading.value = false
  }
}

function openDialog(row) {
  Object.assign(form, empty(), row ? {
    id: row.id, username: row.username, nickname: row.nickname,
    phone: row.phone || '', remark: row.remark || '', status: row.status
  } : {})
  dialog.visible = true
}

async function submit() {
  await formRef.value.validate()
  dialog.saving = true
  try {
    const data = { ...form, password: form.password || null }
    if (form.id) await jibaoAccountApi.update(data)
    else await jibaoAccountApi.add(data)
    ElMessage.success('已保存')
    dialog.visible = false
    load()
  } finally {
    dialog.saving = false
  }
}

onMounted(load)
defineExpose({ load, openDialog, submit, form })
</script>

<style scoped>
.toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.toolbar-tip { color: var(--el-text-color-secondary); font-size: 13px; }
</style>
