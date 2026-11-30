<template>
  <el-drawer :model-value="modelValue" :title="drawerTitle" size="64%"
             @update:model-value="(v) => emit('update:modelValue', v)" @open="load">
    <div class="table-card">
      <div class="toolbar">
        <span class="section-title">
          渠道跟进记录
          <span class="hint">— 每次电话、拜访、带客看仓后追加一条；保存后自动更新渠道的最近跟进日期与累计次数</span>
        </span>
        <el-button type="primary" @click="openDialog"><el-icon><Plus /></el-icon>新增跟进</el-button>
      </div>

      <div v-if="isMobile" v-loading="loading" class="follow-timeline">
        <div v-for="row in list" :key="row.id" class="ft-card">
          <div class="ft-head">
            <strong>{{ row.followDate || '—' }}</strong>
            <div class="ft-tags">
              <el-tag size="small" effect="plain">{{ row.type || '跟进' }}</el-tag>
              <el-tag v-if="row.coopChange" :type="changeType(row.coopChange)" size="small">{{ row.coopChange }}</el-tag>
            </div>
          </div>
          <div class="ft-content">{{ row.content }}</div>
          <div v-if="row.referralClient" class="ft-sub">推荐客户：{{ row.referralClient }}</div>
          <div v-if="row.result" class="ft-sub">待办/结果：{{ row.result }}</div>
          <div class="ft-foot">
            <span>跟进人：{{ row.followBy || '—' }}</span>
            <span v-if="row.nextFollow">下次：{{ row.nextFollow }}</span>
          </div>
        </div>
      </div>

      <el-table v-else :data="list" v-loading="loading" border stripe>
        <el-table-column type="index" label="序号" width="70" />
        <el-table-column prop="followNo" label="跟进编号" width="120" />
        <el-table-column prop="followDate" label="跟进日期" width="120" />
        <el-table-column prop="type" label="跟进方式" width="120" />
        <el-table-column prop="followBy" label="跟进人" width="100" />
        <el-table-column prop="content" label="沟通要点" min-width="220" show-overflow-tooltip />
        <el-table-column prop="referralClient" label="推荐客户/需求" min-width="180" show-overflow-tooltip />
        <el-table-column label="合作意向" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.coopChange" :type="changeType(row.coopChange)" size="small">
              {{ row.coopChange }}
            </el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column prop="nextFollow" label="下次跟进计划" width="170" />
        <el-table-column prop="result" label="跟进结果/待办" min-width="180" show-overflow-tooltip />
      </el-table>
      <div v-if="!loading && list.length === 0" class="empty-tip">还没有跟进记录，点右上角「新增跟进」开始</div>
    </div>

    <el-dialog v-model="dialogVisible" append-to-body title="新增渠道跟进记录" width="720px">
      <el-form :model="form" label-width="120px" ref="formRef" :rules="rules">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="跟进日期" prop="followDate">
              <el-date-picker v-model="form.followDate" type="date" value-format="YYYY-MM-DD"
                              placeholder="选择日期" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="跟进方式" prop="type">
              <el-select v-model="form.type" placeholder="请选择" style="width: 100%">
                <el-option v-for="t in AGENCY_FOLLOW_TYPE_OPTIONS" :key="t" :label="t" :value="t" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="跟进人">
              <el-input v-model="form.followBy" placeholder="如：小林" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="合作意向变化">
              <el-select v-model="form.coopChange" placeholder="请选择" clearable style="width: 100%">
                <el-option v-for="c in COOP_CHANGE_OPTIONS" :key="c" :label="c" :value="c" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="沟通要点" prop="content">
              <el-input v-model="form.content" type="textarea" :rows="3"
                        placeholder="聊了什么：佣金政策、房源推介、对方手头客户情况等" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="推荐客户/需求">
              <el-input v-model="form.referralClient" type="textarea" :rows="2"
                        placeholder="如：推荐某电商客户，需 800㎡ 仓库分租" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="下次跟进计划">
              <el-date-picker v-model="form.nextFollow" type="datetime" value-format="YYYY-MM-DD HH:mm:ss"
                              placeholder="选择时间" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="跟进结果/待办">
              <el-input v-model="form.result" type="textarea" :rows="2"
                        placeholder="如：已发最新房源表，下周带客看仓" />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </el-drawer>
</template>

<script setup>
import { parkToday as today } from '@/utils/parkDate'
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { channelApi } from '@/api/crm'
import { useResponsive } from '@/composables/useResponsive'
import { AGENCY_FOLLOW_TYPE_OPTIONS, COOP_CHANGE_OPTIONS } from './agencyOptions'

const { isMobile } = useResponsive()

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  agency: { type: Object, default: null }
})
// saved 让父页面刷新列表——跟进统计由后端回写
const emit = defineEmits(['update:modelValue', 'saved'])

const channelId = computed(() => props.agency?.id || null)
const drawerTitle = computed(() =>
  props.agency ? `跟进记录 · ${props.agency.agencyNo || ''} ${props.agency.name || ''}` : '跟进记录')

const changeType = (c) => {
  if (c === '明显升温') return 'success'
  if (c === '降温' || c === '暂停合作') return 'danger'
  return 'info'
}

const loading = ref(false)
const list = ref([])

async function load() {
  if (!channelId.value) return
  loading.value = true
  try {
    list.value = await channelApi.followList(channelId.value)
  } finally {
    loading.value = false
  }
}

watch(channelId, () => { list.value = [] })

const formRef = ref()
const dialogVisible = ref(false)
const saving = ref(false)
const defaultForm = () => ({
  followDate: today(), type: '电话', followBy: '', coopChange: '',
  content: '', referralClient: '', nextFollow: '', result: ''
})
const form = reactive(defaultForm())
const rules = {
  followDate: [{ required: true, message: '请选择跟进日期', trigger: 'change' }],
  type: [{ required: true, message: '请选择跟进方式', trigger: 'change' }],
  content: [{ required: true, message: '请填写沟通要点', trigger: 'blur' }]
}

function openDialog() {
  Object.assign(form, defaultForm())
  dialogVisible.value = true
}

async function submit() {
  await formRef.value.validate()
  saving.value = true
  try {
    await channelApi.addFollow({ ...form, channelId: channelId.value, nextFollow: form.nextFollow || null })
    ElMessage.success('跟进记录已保存')
    dialogVisible.value = false
    await load()
    emit('saved')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.section-title { font-size: 15px; font-weight: 600; color: #303133; }
.hint { font-size: 13px; font-weight: 400; color: #909399; }
.toolbar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; gap: 8px; }
.empty-tip { text-align: center; color: #909399; padding: 16px 0; }
.follow-timeline { display: flex; flex-direction: column; gap: 10px; }
.ft-card { padding: 12px; border-radius: 10px; border: 1px solid var(--border, #ebedf0); background: var(--bg-subtle, #f8f9fb); }
.ft-head { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 6px; font-size: 13px; }
.ft-tags { display: flex; gap: 4px; flex-wrap: wrap; }
.ft-content { font-size: 13.5px; line-height: 1.55; color: var(--text-title, #111827); white-space: pre-wrap; }
.ft-sub { margin-top: 6px; font-size: 12.5px; color: var(--text-secondary, #6b7280); line-height: 1.45; }
.ft-foot { margin-top: 8px; padding-top: 6px; border-top: 1px dashed var(--border, #e5e7eb); display: flex; justify-content: space-between; flex-wrap: wrap; gap: 6px; font-size: 11.5px; color: var(--text-muted, #9aa1ac); }
</style>
