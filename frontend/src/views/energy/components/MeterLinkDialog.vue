<template>
  <el-dialog :model-value="modelValue" :title="`${energyType}表关联规则（共用分摊 / 子表扣减）`" width="780px"
             destroy-on-close @update:model-value="(v) => $emit('update:modelValue', v)" @open="loadLinks">
    <div class="link-tip">
      所有关联规则均基于各表原始读数差值自动核算，不改动原始抄表记录、不影响未关联表计及已确认出账的历史月份。
      <br />
      · <strong>共用分摊 (SPLIT)</strong>：来源表保留 (1 − 比例)，目标表加上 来源表原始用量 × 比例（如云帕与云山共用表各占 50%）。
      <br />
      · <strong>子表扣减 (DEDUCT)</strong>：目标表减去 来源表原始用量 × 比例，来源表自身用量不变（如中印总表扣除云山水表 100%）。
    </div>

    <el-table :data="links" v-loading="loading" border size="small" style="margin-bottom: 14px">
      <el-table-column label="来源表计" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">{{ meterLabel(row.sourceMeterId) }}</template>
      </el-table-column>
      <el-table-column label="关联方式" width="110" align="center">
        <template #default="{ row }">
          <el-tag :type="row.linkType === 'SPLIT' ? 'primary' : 'warning'" size="small">
            {{ row.linkType === 'SPLIT' ? '共用分摊' : '子表扣减' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="目标表计" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">{{ meterLabel(row.targetMeterId) }}</template>
      </el-table-column>
      <el-table-column label="比例" width="80" align="right">
        <template #default="{ row }">{{ formatPct(row.ratio) }}</template>
      </el-table-column>
      <el-table-column label="生效起月" width="90" align="center">
        <template #default="{ row }">{{ row.effectiveFrom || '全部草稿' }}</template>
      </el-table-column>
      <el-table-column prop="remark" label="说明" min-width="140" show-overflow-tooltip />
      <el-table-column label="启用" width="65" align="center">
        <template #default="{ row }">
          <el-switch :model-value="row.status === 1" size="small" :disabled="locked" @change="(v) => toggleStatus(row, v)" />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="65" align="center">
        <template #default="{ row }">
          <el-button link type="danger" size="small" :disabled="locked" @click="removeLink(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="!locked" class="add-box">
      <div class="add-title">新增表计关联规则</div>
      <el-form :model="form" label-width="82px" size="small">
        <el-row :gutter="10">
          <el-col :span="12">
            <el-form-item label="来源表计" required>
              <el-select v-model="form.sourceMeterId" filterable placeholder="选择来源表" style="width: 100%">
                <el-option v-for="m in meters" :key="m.meterId" :label="formatMeterOption(m)" :value="m.meterId" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="目标表计" required>
              <el-select v-model="form.targetMeterId" filterable placeholder="选择目标表" style="width: 100%">
                <el-option v-for="m in meters" :key="m.meterId" :label="formatMeterOption(m)" :value="m.meterId" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="关联方式" required>
              <el-select v-model="form.linkType" style="width: 100%" @change="onTypeChange">
                <el-option label="共用分摊 (SPLIT)" value="SPLIT" />
                <el-option label="子表扣减 (DEDUCT)" value="DEDUCT" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="比例(%)" required>
              <el-input-number v-model="form.percent" :min="0.01" :max="100" :precision="2" :controls="false" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="生效起月">
              <el-input v-model="form.effectiveFrom" placeholder="如 2026-11" clearable />
            </el-form-item>
          </el-col>
          <el-col :span="18">
            <el-form-item label="规则说明">
              <el-input v-model="form.remark" placeholder="如：一楼云帕与云山共用表各占50%" />
            </el-form-item>
          </el-col>
          <el-col :span="6" style="text-align: right">
            <el-button type="primary" size="small" :loading="saving" @click="addLink">添加规则</el-button>
          </el-col>
        </el-row>
      </el-form>
    </div>

    <template #footer>
      <el-button @click="$emit('update:modelValue', false)">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { feePeriodApi } from '@/api/energy'

const props = defineProps({
  modelValue: Boolean,
  energyType: { type: String, default: '水' },
  meters: { type: Array, default: () => [] },
  currentPeriod: { type: String, default: '' },
  locked: { type: Boolean, default: false }
})
const emit = defineEmits(['update:modelValue', 'saved'])

const loading = ref(false)
const saving = ref(false)
const links = ref([])
const form = reactive({
  sourceMeterId: null,
  targetMeterId: null,
  linkType: 'SPLIT',
  percent: 50,
  effectiveFrom: '',
  remark: ''
})

function formatMeterOption(m) {
  const name = m.customerName || m.tenantName || '-'
  return `${m.area || ''} · ${name} (${m.code || m.meterId})`.trim()
}

function meterLabel(id) {
  const m = (props.meters || []).find(x => x.meterId === id)
  return m ? `${m.area || ''} ${m.customerName || m.tenantName || m.code || ''}`.trim() : `#${id}`
}

function formatPct(ratio) {
  const v = Math.round(Number(ratio || 0) * 10000) / 100
  return `${v}%`
}

function onTypeChange(t) {
  if (t === 'SPLIT' && form.percent === 100) form.percent = 50
  if (t === 'DEDUCT' && form.percent === 50) form.percent = 100
}

async function loadLinks() {
  form.effectiveFrom = props.currentPeriod || ''
  loading.value = true
  try {
    links.value = (await feePeriodApi.meterLinks(props.energyType)) || []
  } finally {
    loading.value = false
  }
}

async function addLink() {
  if (!form.sourceMeterId || !form.targetMeterId) return ElMessage.warning('请选择来源表计与目标表计')
  if (form.sourceMeterId === form.targetMeterId) return ElMessage.warning('来源表计与目标表计不能相同')
  saving.value = true
  try {
    await feePeriodApi.saveMeterLink({
      sourceMeterId: form.sourceMeterId,
      targetMeterId: form.targetMeterId,
      linkType: form.linkType,
      ratio: Math.round(Number(form.percent || 0) * 100) / 10000,
      effectiveFrom: form.effectiveFrom?.trim() || null,
      remark: form.remark?.trim() || null,
      status: 1
    })
    ElMessage.success('已添加表计关联规则')
    form.sourceMeterId = null
    form.targetMeterId = null
    form.remark = ''
    await loadLinks()
    emit('saved')
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row, enabled) {
  await feePeriodApi.saveMeterLink({ ...row, status: enabled ? 1 : 0 })
  row.status = enabled ? 1 : 0
  ElMessage.success(enabled ? '已启用该关联规则' : '已停用该关联规则')
  emit('saved')
}

async function removeLink(row) {
  await ElMessageBox.confirm('确定删除这条表计关联规则？删除后未出账月份将按原始表计读数独立计算。', '删除关联规则', {
    type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消'
  })
  await feePeriodApi.deleteMeterLink(row.id)
  ElMessage.success('已删除关联规则')
  await loadLinks()
  emit('saved')
}
</script>

<style scoped>
.link-tip {
  margin-bottom: 12px;
  padding: 8px 12px;
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
  font-size: 12px;
  line-height: 1.65;
  color: var(--el-text-color-secondary);
}
.add-box {
  padding: 12px 14px 4px;
  border-radius: 8px;
  border: 1px dashed var(--el-border-color);
  background: var(--el-fill-color-blank);
}
.add-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 10px;
  color: var(--el-text-color-primary);
}
</style>
