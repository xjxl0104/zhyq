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

      <el-card shadow="never" style="margin-bottom: 16px">
        <template #header>
          <strong>池一 · 基础业务费池（按折算标单超额累进：≤5,000单/日 0.15元/单，&gt;5,000单/日 0.10元/单）</strong>
        </template>
        <div class="pool-note">
          <div><b>大盘固定切分：</b>直辖 P4 为「平台大盘 15%（平台净留 13% + 内部归口管家 2%）+ 驻仓 P0 15% + 外部团队池 70%」；独立新孵化 P4（单层孵化）为「平台大盘 12%（净留 10% + 归口管家 2%）+ 原孵化 P4 8%（侧翼达标发，未达标归平台）+ 驻仓 P0 15% + 新 P4 团队池 65%」。</div>
          <div><b>池一与督导/归口区分：</b>池一不单设 10% 督导栏——外部各级上级（P2/P3/P4）已在 70%/65% 团队池内按工分分享；外部关联的直营 D/M 为<b>内部归口管家</b>，从平台大盘拿 2%（M 独享 2%，或 D3+ 跟单 1.5% + M 统筹 0.5%）。直营直带独立散客 P1 时，池一按 49% 散客 P1 + 6% D + 2% M + 15% P0 + 28% 系统/直营留存分配。</div>
        </div>
        <el-table :data="pool1Matrix" border size="small">
          <el-table-column prop="scene" label="项目岗位协同形态（共 8 种）" min-width="180" />
          <el-table-column prop="weights" label="团队内部默认比（P4可微调）" min-width="185" />
          <el-table-column prop="directTotal" label="直辖 P4 总盘穿透（合 70%）" min-width="205" />
          <el-table-column prop="spinOffTotal" label="新立 P4 总盘穿透（合 65%）" min-width="215" />
          <el-table-column prop="pool2Direct" label="池二 35% 主拓" width="105" align="center" />
          <el-table-column prop="pool2Supervisor" label="池二 10% 督导归属（最近直接上级）" min-width="185" />
        </el-table>
      </el-card>

      <el-card shadow="never">
        <template #header>
          <strong>池二 · 溢价议价激励池（按真实发货票数 × 溢价差额核算，不乘大件折算系数）</strong>
        </template>
        <el-table :data="pool2Matrix" border size="small">
          <el-table-column prop="role" label="分配对象" min-width="210" />
          <el-table-column prop="ratio" label="分配比例" width="145" align="center" />
          <el-table-column prop="note" label="口径与归属说明（区分「督导岗」与「内部归口管家」）" min-width="380" />
        </el-table>
      </el-card>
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
  { scene: '① P4 单人直拓', weights: 'P4 100%', directTotal: 'P4 70.0%', spinOffTotal: '新P4 65.0%', pool2Direct: 'P4', pool2Supervisor: '无督导 → 10% 归平台净留' },
  { scene: '② P4 + P1（缺 P2/P3）', weights: 'P1 70% : P4 30%', directTotal: 'P1 49.0% · P4 21.0%', spinOffTotal: 'P1 45.5% · 新P4 19.5%', pool2Direct: 'P1', pool2Supervisor: '给 P4' },
  { scene: '③ P4 + P2（P2 直拓）', weights: 'P2 75% : P4 25%', directTotal: 'P2 52.5% · P4 17.5%', spinOffTotal: 'P2 48.75% · 新P4 16.25%', pool2Direct: 'P2', pool2Supervisor: '给 P4' },
  { scene: '④ P4 + P3（P3 直拓）', weights: 'P3 80% : P4 20%', directTotal: 'P3 56.0% · P4 14.0%', spinOffTotal: 'P3 52.0% · 新P4 13.0%', pool2Direct: 'P3', pool2Supervisor: '给 P4' },
  { scene: '⑤ P4 + P2 + P1（缺 P3）', weights: 'P1 60% : P2 20% : P4 20%', directTotal: 'P1 42.0% · P2 14.0% · P4 14.0%', spinOffTotal: 'P1 39.0% · P2 13.0% · 新P4 13.0%', pool2Direct: 'P1', pool2Supervisor: '给 P2' },
  { scene: '⑥ P4 + P3 + P1（缺 P2）', weights: 'P1 60% : P3 20% : P4 20%', directTotal: 'P1 42.0% · P3 14.0% · P4 14.0%', spinOffTotal: 'P1 39.0% · P3 13.0% · 新P4 13.0%', pool2Direct: 'P1', pool2Supervisor: '给 P3（P4 不拿）' },
  { scene: '⑦ P4 + P3 + P2（P2 直拓）', weights: 'P2 65% : P3 15% : P4 20%', directTotal: 'P2 45.5% · P3 10.5% · P4 14.0%', spinOffTotal: 'P2 42.25% · P3 9.75% · 新P4 13.0%', pool2Direct: 'P2', pool2Supervisor: '给 P3（P4 不拿）' },
  { scene: '⑧ P4 → P3 → P2 → P1（满编）', weights: 'P1 55% : P2 10% : P3 15% : P4 20%', directTotal: 'P1 38.5% · P2 7.0% · P3 10.5% · P4 14.0%', spinOffTotal: 'P1 35.75% · P2 6.5% · P3 9.75% · 新P4 13.0%', pool2Direct: 'P1', pool2Supervisor: '给 P2（P3/P4 不拿）' }
]
const pool2Matrix = [
  { role: '承接作业云仓', ratio: '25%', note: '履约溢价分成' },
  { role: '平台净留', ratio: '23%（无督导 33%）', note: '无合法直接上级（如 P4 单人直拓、虚拟 P4 池无实人上级或上级清退）时，10% 督导份额自动归平台净留' },
  { role: '内部归口管家（外部关联直营 D/M）', ratio: '2%', note: '从平台大盘 25% 切出：M 直管独享 2%，或指派 D3+ 协管按 D 1.5% + M 0.5% 切分（与「督导岗」相互独立）' },
  { role: '驻仓客户经理 P0', ratio: '5%', note: '全轨道无差别护价激励' },
  { role: '主拓业务岗', ratio: '35%', note: '客户首拓主责人员（外部单给主拓 P1/P2/P3/P4；直营直带散客单给散客 P1）' },
  { role: '督导岗（主拓最近一位直接上级）', ratio: '10%', note: '外部成建制单发给主拓最近外部直接上级（P2 / P3 / P4，并非关联直营 D/M）；仅直营直带独立散客 P1 时由直带 D(7%) + M(3%) 领取（M 单带拿满 10%）' }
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
.pool-note { font-size: 12px; color: var(--el-text-color-regular); line-height: 1.65; background: var(--el-fill-color-lighter); padding: 10px 12px; border-radius: 6px; margin-bottom: 12px; }
</style>
