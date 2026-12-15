<template>
  <div class="flags-panel" v-loading="loading">
    <div class="flags-head">
      <div>
        <h3 class="flags-title">V3.1 全域灰度开关状态总览与环境就绪自检</h3>
        <p class="flags-sub">实时读取当前服务端生效的 15 项 V3.1 灰度开关与账本切账日；按《灰度发布手册》建议分 4 批在服务端环境变量开启后重启生效</p>
      </div>
      <div class="flags-actions">
        <el-button size="small" @click="load">刷新状态</el-button>
        <el-button size="small" type="primary" plain @click="copyEnvTemplate">一键复制全量开启环境变量模板</el-button>
      </div>
    </div>

    <el-row :gutter="12" class="kpi-row">
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">已开启灰度开关</div>
          <div class="kpi-val primary">{{ readiness.enabledFlagCount || 0 }} / {{ readiness.totalFlagCount || 15 }}</div>
          <div class="kpi-sub">未开启项按保守兜底逻辑运行</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">双池账本切账日</div>
          <div class="kpi-val success">{{ readiness.ledgerCutoverDate || '2000-01-01' }}</div>
          <div class="kpi-sub">全量出库统一进 V3 双池不双付</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">在职直营 / 外部伙伴</div>
          <div class="kpi-val">{{ readiness.directStaffCount || 0 }} / {{ readiness.externalPartnerCount || 0 }} <span class="unit">人</span></div>
          <div class="kpi-sub">D/M 与 P1~P4 测试基础档案</div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="kpi-card">
          <div class="kpi-label">在线云仓 / S1~S6规则</div>
          <div class="kpi-val">{{ readiness.onlineWarehouseCount || 0 }} 仓 / {{ readiness.actionRuleCount || 0 }} 阶</div>
          <div class="kpi-sub">满足全链路端到端实测条件</div>
        </div>
      </el-col>
    </el-row>

    <el-table :data="flags" border stripe size="small">
      <el-table-column prop="batch" label="灰度批次" width="135">
        <template #default="{ row }">
          <el-tag size="small" effect="plain">{{ row.batch }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="开关名称 / 配置键" min-width="250">
        <template #default="{ row }">
          <div style="font-weight: 600; color: #0f172a">{{ row.name }}</div>
          <code class="key-code">{{ row.key }}</code>
        </template>
      </el-table-column>
      <el-table-column prop="module" label="对应业务模块" width="175" />
      <el-table-column label="当前状态" width="105" align="center">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" effect="dark" size="small">
            {{ row.enabled ? '已开启' : '未开启' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="desc" label="开启影响与业务说明" min-width="280" />
    </el-table>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { marketingV3Api } from '@/api/marketingV3'

const loading = ref(false)
const flags = ref([])
const readiness = ref({})

async function load() {
  loading.value = true
  try {
    const res = await marketingV3Api.v3FeatureFlags()
    const d = res?.data || res || {}
    flags.value = d.flags || []
    readiness.value = d.readiness || {}
  } finally {
    loading.value = false
  }
}

async function copyEnvTemplate() {
  const lines = flags.value.map(f => `${f.envName}=true`)
  const text = lines.join('\n')
  try {
    if (navigator?.clipboard?.writeText) await navigator.clipboard.writeText(text)
    ElMessage.success(`已复制 ${lines.length} 项 V3.1 灰度开关环境变量模板`)
  } catch {
    ElMessage.info('请手动从列表配置键设置环境变量')
  }
}

onMounted(load)
</script>

<style scoped>
.flags-panel { background: #fff; padding: 16px 20px; border-radius: 10px; border: 1px solid #e2e8f0; display: flex; flex-direction: column; gap: 14px; }
.flags-head { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 10px; }
.flags-title { margin: 0 0 4px; font-size: 16px; color: #0f172a; }
.flags-sub { margin: 0; font-size: 12px; color: #64748b; }
.flags-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.kpi-card { background: #f8fafc; padding: 12px 14px; border-radius: 8px; border: 1px solid #e2e8f0; }
.kpi-label { font-size: 12px; color: #64748b; }
.kpi-val { font-size: 20px; font-weight: 700; color: #0f172a; margin: 4px 0; }
.kpi-val.primary { color: #2563eb; }
.kpi-val.success { color: #16a34a; }
.unit { font-size: 12px; font-weight: 400; color: #64748b; }
.kpi-sub { font-size: 12px; color: #94a3b8; }
.key-code { font-size: 11px; color: #64748b; }
</style>
