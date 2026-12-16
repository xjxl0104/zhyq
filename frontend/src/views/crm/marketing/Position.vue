<template>
  <div class="page-container mkt-page">
    <div class="table-card">
      <div class="toolbar">
        <span class="title">角色称号、自动升级条件与分润标准</span>
        <el-button type="success" plain :loading="reviewing" @click="reviewNow">立即检测自动升级</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存设置</el-button>
      </div>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        style="margin-bottom: 14px"
        title="双池绩效体系：驻仓 P0 享池一 15% + 池二 5% 护价奖；外部伙伴 P1/P2/P3 达标自动升级（P1→P2→P3→P4），升级前已签合同永久锁定原职级标准，升级后新签合同按新标准执行。"
      />
      <el-table :data="list" v-loading="loading" border>
        <el-table-column prop="code" label="角色" width="75" align="center" />
        <el-table-column label="称号" min-width="155">
          <template #default="{ row }">
            <el-input v-model="row.name" :aria-label="`${row.code} 称号`" size="small" />
          </template>
        </el-table-column>
        <el-table-column label="自动升级" width="110" align="center">
          <template #default="{ row }">
            <el-switch
              v-if="['P2', 'P3', 'P4'].includes(row.code)"
              v-model="row.autoPromoteEnabled"
              :active-value="1"
              :inactive-value="0"
              :aria-label="`${row.code} 开启自动升级`"
            />
            <span v-else class="hint">{{ row.code === 'P0' ? '不适用' : '初始职级' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="升级条件：在履约客户(户)" width="170" align="center">
          <template #default="{ row }">
            <el-input-number
              v-if="['P2', 'P3', 'P4'].includes(row.code)"
              v-model="row.promoteClients"
              :min="0"
              :max="99999"
              :step="1"
              :precision="0"
              size="small"
              controls-position="right"
              :aria-label="`${row.code} 履约客户门槛`"
            />
            <span v-else class="hint">—</span>
          </template>
        </el-table-column>
        <el-table-column label="升级条件：近90天有效单量" width="195" align="center">
          <template #default="{ row }">
            <el-input-number
              v-if="['P2', 'P3', 'P4'].includes(row.code)"
              v-model="row.promoteOrders90d"
              :min="0"
              :max="999999999"
              :step="10000"
              :precision="0"
              size="small"
              controls-position="right"
              :aria-label="`${row.code} 90天单量门槛`"
            />
            <span v-else class="hint">—</span>
          </template>
        </el-table-column>
        <el-table-column label="默认分润标准(%)" width="155" align="center">
          <template #default="{ row }">
            <el-input-number
              v-model="row.defaultCommissionRate"
              :min="0"
              :max="100"
              :step="5"
              :precision="2"
              size="small"
              controls-position="right"
              :aria-label="`${row.code} 分润标准比例`"
            />
          </template>
        </el-table-column>
        <el-table-column label="按单定价权限" width="155" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.code === 'P0'" type="warning">池一 15% + 池二 5%</el-tag>
            <el-tag v-else :type="row.code === 'P4' ? 'success' : 'info'">
              {{ row.code === 'P4' ? '可自定义金额' : '由 P4 设置金额' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="锁定客户上限" width="165" align="center">
          <template #default="{ row }">
            <el-input-number
              v-model="row.lockCap"
              :min="0"
              :max="2147483647"
              :step="1"
              :precision="0"
              :aria-label="`${row.code} 锁定客户上限`"
              size="small"
              controls-position="right"
            />
          </template>
        </el-table-column>
      </el-table>
      <p class="hint">
        系统每日凌晨 02:30 自动复核全量在职 P1/P2/P3 业绩达标情况，也可点击右上角「立即检测自动升级」立即执行。升级时系统自动将升级前既有合同锁定为原职级绩效快照，升级后新签合同按新职级标准核算。
      </p>
    </div>

    <!-- 双池绩效分配标准总览（池一基础业务费 + 池二溢价议价激励） -->
    <div class="table-card" style="margin-top: 16px">
      <div class="toolbar">
        <span class="title">双池绩效分配标准总览（池一基础业务费 · 池二溢价议价激励）</span>
      </div>
      <el-row :gutter="16">
        <el-col :xs="24" :md="14">
          <el-card shadow="never">
            <template #header>
              <strong>池一 · 基础业务费池（按折算标单超额累进：≤5,000单/日 0.15元/单，&gt;5,000单/日 0.10元/单）</strong>
            </template>
            <el-table :data="pool1Matrix" border size="small">
              <el-table-column prop="scene" label="组织形态 / 分配组合" min-width="175" />
              <el-table-column prop="platform" label="平台大盘(含2%归口)" width="140" align="center" />
              <el-table-column prop="p0" label="驻仓 P0" width="85" align="center" />
              <el-table-column prop="team" label="外部团队池默认比例（P4可微调）" min-width="210" />
            </el-table>
          </el-card>
        </el-col>
        <el-col :xs="24" :md="10">
          <el-card shadow="never">
            <template #header>
              <strong>池二 · 溢价议价激励池（按真实票数 V_raw × 溢价差额核算，不乘大件系数）</strong>
            </template>
            <el-table :data="pool2Matrix" border size="small">
              <el-table-column prop="role" label="分配对象" min-width="135" />
              <el-table-column prop="ratio" label="分配比例" width="95" align="center" />
              <el-table-column prop="note" label="说明" min-width="150" />
            </el-table>
          </el-card>
        </el-col>
      </el-row>
    </div>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { mktPositionApi } from '@/api/marketing'

const loading = ref(false)
const saving = ref(false)
const reviewing = ref(false)
const list = ref([])
const pool1Matrix = [
  { scene: '直辖 P4 本人直拓', platform: '15%（净13%+归2%）', p0: '15%', team: 'P4 独享总盘 70.0%（0.105 / 0.070 元）' },
  { scene: '直辖 P1 + P4', platform: '15%（净13%+归2%）', p0: '15%', team: 'P1 49.0% + P4 21.0%（合计 70%）' },
  { scene: '直辖 P1 + P2/P3 + P4', platform: '15%（净13%+归2%）', p0: '15%', team: 'P1 42.0% + P2/P3 14.0% + P4 14.0%' },
  { scene: '直辖 P2 + P3 + P4', platform: '15%（净13%+归2%）', p0: '15%', team: 'P2 45.5% + P3 10.5% + P4 14.0%' },
  { scene: '独立新孵化 P4（单层孵化）', platform: '12%（净10%+归2%）', p0: '15%', team: '原孵化 P4 8% + 新 P4 团队总池 65%' }
]
const pool2Matrix = [
  { role: '承接作业云仓', ratio: '25%', note: '履约溢价分成' },
  { role: '平台大盘', ratio: '25%', note: '平台净留 23% + 归口管家 2%' },
  { role: '驻仓客户经理 P0', ratio: '5%', note: '全轨道无差别护价奖' },
  { role: '主拓业务岗', ratio: '35%', note: '客户首拓主责人员' },
  { role: '督导 / 上级', ratio: '10%', note: '所属 P4 或直营经理督导激励' }
]

async function load() {
  loading.value = true
  try {
    const rows = await mktPositionApi.list()
    list.value = (rows || []).map(p => ({
      ...p,
      promoteClients: p.promoteClients ?? 0,
      promoteOrders90d: p.promoteOrders90d ?? 0,
      autoPromoteEnabled: p.autoPromoteEnabled ?? (['P2', 'P3', 'P4'].includes(p.code) ? 1 : 0),
      defaultCommissionRate: p.defaultCommissionRate ?? p.sharePct ?? 0
    }))
  } finally {
    loading.value = false
  }
}

function validate() {
  for (const p of list.value) {
    if (!p.name?.trim()) return `请填写 ${p.code} 的称号`
    if (!Number.isInteger(p.lockCap) || p.lockCap < 0 || p.lockCap > 2147483647) {
      return `${p.code} 的锁定客户上限须为有效的非负整数`
    }
    if (p.promoteClients != null && (!Number.isInteger(p.promoteClients) || p.promoteClients < 0)) {
      return `${p.code} 的履约客户数门槛须为非负整数`
    }
    if (p.promoteOrders90d != null && (!Number.isInteger(p.promoteOrders90d) || p.promoteOrders90d < 0)) {
      return `${p.code} 的近90天有效单量门槛须为非负整数`
    }
    const rate = Number(p.defaultCommissionRate)
    if (Number.isNaN(rate) || rate < 0 || rate > 100) {
      return `${p.code} 的默认分润标准比例须在 0 ~ 100 之间`
    }
  }
  return null
}

async function save() {
  const err = validate()
  if (err) return ElMessage.error(err)
  saving.value = true
  try {
    await mktPositionApi.update(list.value.map(({
      id, name, lockCap, promoteClients, promoteOrders90d, autoPromoteEnabled, defaultCommissionRate
    }) => ({
      id,
      name: name.trim(),
      lockCap,
      promoteClients,
      promoteOrders90d,
      autoPromoteEnabled,
      defaultCommissionRate
    })))
    ElMessage.success('已保存')
    await load()
  } finally {
    saving.value = false
  }
}

async function reviewNow() {
  reviewing.value = true
  try {
    const changed = await mktPositionApi.reviewNow()
    ElMessage.success(changed > 0 ? `自动升级检测完成，共升级 ${changed} 人（老合同分润标准已锁定不变）` : '自动升级检测完成，当前无新增达标升级人员')
  } finally {
    reviewing.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.toolbar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin-bottom: 12px; }
.title { font-weight: 600; margin-right: auto; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; margin-top: 12px; }
</style>
