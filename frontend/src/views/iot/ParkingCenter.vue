<template>
  <div class="page-container parking-center">
    <!-- 顶部栏 -->
    <div class="page-header">
      <div>
        <h3 class="page-title">智慧物联 · 智慧停车场中心</h3>
        <div class="header-sub">
          <el-tag :type="overview.configured ? 'success' : 'warning'" size="small" effect="plain">
            {{ overview.configured ? '已接入海康 PMS 停车接口' : '待配置海康 OpenAPI 凭据' }}
          </el-tag>
          <span class="sub-tip">实时同步车位余位、在场车辆、进出过车记录与园区固定车白名单</span>
        </div>
      </div>
      <div class="header-actions">
        <el-button type="primary" plain :loading="loadingOverview" @click="reloadAll">刷新</el-button>
      </div>
    </div>

    <el-alert
      v-if="overview.hint"
      :title="overview.configured ? '海康 PMS 停车接口已就绪，等待录入车场/道闸' : '尚未配置海康 OpenAPI 凭据'"
      :type="overview.configured ? 'info' : 'warning'"
      :description="overview.hint"
      show-icon
      :closable="false"
    />

    <!-- KPI 卡片 -->
    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-label">接入车场数</div>
        <div class="stat-value">{{ overview.parkCount }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">总车位数</div>
        <div class="stat-value is-primary">{{ overview.totalSpace }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">剩余车位</div>
        <div class="stat-value is-success">{{ overview.leftSpace }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">当前在场车辆</div>
        <div class="stat-value is-warn">{{ overview.inParkCount }}</div>
      </div>
    </div>

    <el-tabs v-model="activeTab" @tab-change="onTabChange">
      <!-- Tab 1: 车场与出入口概览 -->
      <el-tab-pane label="车场与道闸" name="overview">
        <div v-loading="loadingOverview">
          <div v-if="!overview.parks.length" class="empty-panel">
            <div class="empty-panel__title">海康平台当前暂无已录入车场</div>
            <div class="empty-panel__desc">
              海康停车 OpenAPI（车场余位、过车记录、在场车、车辆库、远程抬杆）均已打通授权；
              待现场道闸接入海康 <code>192.168.20.2</code> 后刷新本页即可自动展示数据。
            </div>
          </div>

          <div v-else class="park-grid">
            <div v-for="p in overview.parks" :key="p.parkIndexCode" class="park-card">
              <div class="park-card__title">{{ p.parkName }}</div>
              <div class="park-card__nums">
                <span>剩余 <strong>{{ p.leftPlace }}</strong> / {{ p.totalPlace }} 车位</span>
                <span class="muted">固定车位 {{ p.leftPermPlace }}/{{ p.totalPermPlace }}</span>
              </div>
              <el-progress
                :percentage="calcOccupancy(p.totalPlace, p.leftPlace)"
                :status="p.leftPlace <= 5 && p.totalPlace > 0 ? 'exception' : ''"
              />
            </div>
          </div>

          <div v-if="overview.entrances.length" class="table-card" style="margin-top: 14px">
            <div class="section-title">出入口列表</div>
            <el-table :data="overview.entrances" border stripe>
              <el-table-column prop="entranceName" label="出入口名称" min-width="160" />
              <el-table-column prop="entranceIndexCode" label="出入口编码" min-width="200" show-overflow-tooltip />
              <el-table-column prop="roadNum" label="车道数" width="100" align="center" />
            </el-table>
          </div>

          <div class="roadway-box">
            <span class="roadway-box__label">远程道闸应急反控：</span>
            <el-input v-model="roadwayCode" placeholder="输入海康车道编码 roadwaySyscode" clearable style="width: 260px" />
            <el-button type="primary" size="small" :disabled="!roadwayCode.trim()" @click="controlRoadway(1, '远程开闸')">开闸抬杆</el-button>
            <el-button size="small" :disabled="!roadwayCode.trim()" @click="controlRoadway(0, '远程落杆')">落杆</el-button>
            <el-button type="warning" plain size="small" :disabled="!roadwayCode.trim()" @click="controlRoadway(3, '道闸常开')">常开</el-button>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 2: 在场车辆 -->
      <el-tab-pane label="在场车辆" name="inPark">
        <div class="filter-bar">
          <el-input v-model="inParkQuery.plateNo" placeholder="车牌号（如 粤A88888）" clearable style="width: 200px" @keyup.enter="searchInPark" />
          <el-select v-if="overview.parks.length" v-model="inParkQuery.parkSyscode" placeholder="全部车场" clearable style="width: 180px">
            <el-option v-for="p in overview.parks" :key="p.parkIndexCode" :label="p.parkName" :value="p.parkIndexCode" />
          </el-select>
          <el-button type="primary" :loading="loadingInPark" @click="searchInPark">查询</el-button>
        </div>
        <div class="table-card">
          <el-table :data="inParkList" v-loading="loadingInPark" border stripe>
            <el-table-column prop="plateNo" label="车牌号" width="130" />
            <el-table-column prop="parkName" label="所在车场" min-width="150" />
            <el-table-column label="入场时间" width="180">
              <template #default="{ row }">{{ formatTime(row.inTime) }}</template>
            </el-table-column>
            <el-table-column prop="parkTime" label="停放时长" width="140" />
            <el-table-column prop="cardNo" label="卡号" min-width="120" />
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="inParkTotal"
            v-model:current-page="inParkQuery.pageNo"
            v-model:page-size="inParkQuery.pageSize"
            :page-sizes="[20, 50]"
            @change="loadInPark"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 3: 过车记录 -->
      <el-tab-pane label="过车记录" name="cross">
        <div class="filter-bar">
          <el-input v-model="crossQuery.plateNo" placeholder="车牌号" clearable style="width: 180px" @keyup.enter="searchCross" />
          <el-date-picker
            v-model="crossQuery.timeRange"
            type="datetimerange"
            range-separator="至"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            style="width: 340px"
          />
          <el-button type="primary" :loading="loadingCross" @click="searchCross">查询</el-button>
        </div>
        <div class="table-card">
          <el-table :data="crossList" v-loading="loadingCross" border stripe>
            <el-table-column label="过车时间" width="175">
              <template #default="{ row }">{{ formatTime(row.crossTime) }}</template>
            </el-table-column>
            <el-table-column prop="plateNo" label="车牌号" width="125" />
            <el-table-column label="方向" width="85" align="center">
              <template #default="{ row }">
                <el-tag :type="row.vehicleOut === 1 ? 'warning' : 'success'" size="small">{{ row.vehicleOutLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="parkName" label="车场" min-width="130" />
            <el-table-column label="出入口 / 车道" min-width="160">
              <template #default="{ row }">{{ [row.entranceName, row.roadwayName].filter(Boolean).join(' / ') || '-' }}</template>
            </el-table-column>
            <el-table-column prop="vehicleTypeName" label="车型" width="100" />
            <el-table-column prop="releaseWayName" label="放行方式" width="120" />
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="crossTotal"
            v-model:current-page="crossQuery.pageNo"
            v-model:page-size="crossQuery.pageSize"
            :page-sizes="[20, 50]"
            @change="loadCross"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 4: 固定车 / 白名单 -->
      <el-tab-pane label="固定车 / 白名单" name="vehicles">
        <div class="filter-bar">
          <el-input v-model="vehicleQuery.plateNo" placeholder="车牌号" clearable style="width: 170px" @keyup.enter="searchVehicles" />
          <el-input v-model="vehicleQuery.personName" placeholder="车主姓名" clearable style="width: 160px" @keyup.enter="searchVehicles" />
          <el-button type="primary" :loading="loadingVehicles" @click="searchVehicles">查询</el-button>
          <el-button type="success" :disabled="!overview.configured" @click="openVehicleDialog">新增海康固定车</el-button>
        </div>
        <div class="table-card">
          <el-table :data="vehicleList" v-loading="loadingVehicles" border stripe>
            <el-table-column prop="plateNo" label="车牌号" width="130" />
            <el-table-column prop="personName" label="车主姓名" min-width="120" />
            <el-table-column prop="plateTypeName" label="车牌类型" width="130" />
            <el-table-column prop="vehicleTypeName" label="车辆类型" width="110" />
            <el-table-column prop="description" label="备注" min-width="160" show-overflow-tooltip />
            <el-table-column label="操作" width="100" fixed="right">
              <template #default="{ row }">
                <el-popconfirm title="确认从海康车辆库删除该车？" @confirm="removeVehicle(row.vehicleId)">
                  <template #reference><el-button link type="danger">删除</el-button></template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="vehicleTotal"
            v-model:current-page="vehicleQuery.pageNo"
            v-model:page-size="vehicleQuery.pageSize"
            :page-sizes="[20, 50]"
            @change="loadVehicles"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 5: 本地停车设备台账（保留原有 iot_device 分类='停车' 管理） -->
      <el-tab-pane label="本地设备台账" name="ledger">
        <div class="filter-bar">
          <el-input v-model="ledgerQuery.code" placeholder="设备编号" clearable style="width: 180px" />
          <el-button type="primary" @click="loadLedger">查询</el-button>
          <el-button type="primary" plain @click="openLedgerDialog()">新增停车设备</el-button>
        </div>
        <div class="table-card">
          <el-table :data="ledgerList" v-loading="loadingLedger" border stripe>
            <el-table-column type="index" label="序号" width="65" />
            <el-table-column prop="code" label="编码" min-width="140" />
            <el-table-column prop="name" label="名称" min-width="140" />
            <el-table-column prop="vendor" label="厂商" min-width="120" />
            <el-table-column prop="location" label="位置" min-width="140" />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">{{ deviceStatusMap[row.status] || '未知' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="140" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openLedgerDialog(row)">编辑</el-button>
                <el-popconfirm title="确认删除?" @confirm="removeLedger(row.id)">
                  <template #reference><el-button link type="danger">删除</el-button></template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="ledgerTotal"
            v-model:current-page="ledgerQuery.pageNo"
            v-model:page-size="ledgerQuery.pageSize"
            :page-sizes="[10, 20, 50]"
            @change="loadLedger"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 新增海康固定车弹窗 -->
    <el-dialog v-model="vehicleDialog.visible" title="新增海康固定车 / 白名单" width="460px">
      <el-form :model="vehicleForm" label-width="90px">
        <el-form-item label="车牌号" required>
          <el-input v-model="vehicleForm.plateNo" placeholder="例如：粤A88888" />
        </el-form-item>
        <el-form-item label="关联车主">
          <el-select
            v-model="vehicleForm.personId"
            filterable
            remote
            clearable
            reserve-keyword
            placeholder="输入姓名搜索海康人员库（可选）"
            :remote-method="searchOwners"
            :loading="loadingOwners"
            style="width: 100%"
          >
            <el-option
              v-for="p in ownerOptions"
              :key="p.personId"
              :label="`${p.personName}${p.orgName ? ' · ' + p.orgName : ''}`"
              :value="p.personId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="车牌类型">
          <el-select v-model="vehicleForm.plateType" style="width: 100%">
            <el-option label="标准民用车（蓝牌）" :value="0" />
            <el-option label="新能源车（绿牌）" :value="13" />
          </el-select>
        </el-form-item>
        <el-form-item label="车辆类型">
          <el-select v-model="vehicleForm.vehicleType" style="width: 100%">
            <el-option label="小型车" :value="1" />
            <el-option label="大型车" :value="2" />
            <el-option label="其他车" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="vehicleForm.description" placeholder="如：园区企业高管/月保车" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="vehicleDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="savingVehicle" @click="submitVehicle">确定登记</el-button>
      </template>
    </el-dialog>

    <!-- 本地停车设备弹窗 -->
    <el-dialog v-model="ledgerDialog.visible" :title="ledgerDialog.title" width="480px">
      <el-form :model="ledgerForm" label-width="86px">
        <el-form-item label="设备编号" required><el-input v-model="ledgerForm.code" :disabled="!!ledgerForm.id" /></el-form-item>
        <el-form-item label="设备名称" required><el-input v-model="ledgerForm.name" /></el-form-item>
        <el-form-item label="厂商"><el-input v-model="ledgerForm.vendor" placeholder="海康威视 / 捷顺 / 科拓" /></el-form-item>
        <el-form-item label="位置"><el-input v-model="ledgerForm.location" /></el-form-item>
        <el-form-item label="状态">
          <el-select v-model="ledgerForm.status" style="width: 100%">
            <el-option v-for="(label, val) in deviceStatusMap" :key="val" :label="label" :value="Number(val)" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ledgerDialog.visible = false">取消</el-button>
        <el-button type="primary" @click="submitLedger">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { accessApi, deviceApi, parkingApi } from '@/api/iot'

const deviceStatusMap = { 0: '未激活', 1: '在线', 2: '离线', 3: '故障', 4: '维护', 5: '停用' }

const activeTab = ref('overview')
const loadingOverview = ref(false)
const overview = reactive({
  configured: false,
  parkCount: 0,
  totalSpace: 0,
  leftSpace: 0,
  inParkCount: 0,
  parks: [],
  entrances: [],
  hint: ''
})

const roadwayCode = ref('')

const loadingInPark = ref(false)
const inParkList = ref([])
const inParkTotal = ref(0)
const inParkQuery = reactive({ plateNo: '', parkSyscode: '', pageNo: 1, pageSize: 20 })

const loadingCross = ref(false)
const crossList = ref([])
const crossTotal = ref(0)
const crossQuery = reactive({ plateNo: '', timeRange: [], pageNo: 1, pageSize: 20 })

const loadingVehicles = ref(false)
const vehicleList = ref([])
const vehicleTotal = ref(0)
const vehicleQuery = reactive({ plateNo: '', personName: '', pageNo: 1, pageSize: 20 })

const vehicleDialog = reactive({ visible: false })
const savingVehicle = ref(false)
const vehicleForm = reactive({ plateNo: '', personId: '', plateType: 0, plateColor: 0, vehicleType: 1, description: '' })
const ownerOptions = ref([])
const loadingOwners = ref(false)

const loadingLedger = ref(false)
const ledgerList = ref([])
const ledgerTotal = ref(0)
const ledgerQuery = reactive({ pageNo: 1, pageSize: 10, code: '' })
const ledgerDialog = reactive({ visible: false, title: '' })
const ledgerForm = reactive({ id: null, code: '', name: '', category: '停车', vendor: '', location: '', status: 1 })

function formatTime(raw) {
  if (!raw) return '-'
  return String(raw).replace('T', ' ').replace(/(\.\d+)?([+-]\d{2}:\d{2}|Z)$/, '')
}

function toHikIso(dateVal) {
  if (!dateVal) return undefined
  const d = dateVal instanceof Date ? dateVal : new Date(dateVal)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}+08:00`
}

function calcOccupancy(total, left) {
  if (!total || total <= 0) return 0
  return Math.min(100, Math.max(0, Math.round(((total - (left || 0)) / total) * 100)))
}

async function loadOverview() {
  loadingOverview.value = true
  try {
    const res = await parkingApi.overview()
    Object.assign(overview, res || {})
  } finally {
    loadingOverview.value = false
  }
}

async function controlRoadway(command, label) {
  try {
    await ElMessageBox.confirm(`确认对车道「${roadwayCode.value.trim()}」执行【${label}】？`, '远程道闸控制', {
      confirmButtonText: '确认',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch {
    return
  }
  const res = await parkingApi.controlRoadway({ roadwaySyscode: roadwayCode.value.trim(), command })
  ElMessage.success(`${res?.commandLabel || label}指令已下发`)
}

async function loadInPark() {
  if (!overview.configured) return
  loadingInPark.value = true
  try {
    const res = await parkingApi.inPark({
      plateNo: inParkQuery.plateNo || undefined,
      parkSyscode: inParkQuery.parkSyscode || undefined,
      pageNo: inParkQuery.pageNo,
      pageSize: inParkQuery.pageSize
    })
    inParkList.value = res?.list || []
    inParkTotal.value = res?.total || 0
  } finally {
    loadingInPark.value = false
  }
}

function searchInPark() {
  inParkQuery.pageNo = 1
  loadInPark()
}

async function loadCross() {
  if (!overview.configured) return
  loadingCross.value = true
  try {
    const range = crossQuery.timeRange || []
    const res = await parkingApi.crossRecords({
      plateNo: crossQuery.plateNo || undefined,
      startTime: range[0] ? toHikIso(range[0]) : undefined,
      endTime: range[1] ? toHikIso(range[1]) : undefined,
      pageNo: crossQuery.pageNo,
      pageSize: crossQuery.pageSize
    })
    crossList.value = res?.list || []
    crossTotal.value = res?.total || 0
  } finally {
    loadingCross.value = false
  }
}

function searchCross() {
  crossQuery.pageNo = 1
  loadCross()
}

async function loadVehicles() {
  if (!overview.configured) return
  loadingVehicles.value = true
  try {
    const res = await parkingApi.vehicles({
      plateNo: vehicleQuery.plateNo || undefined,
      personName: vehicleQuery.personName || undefined,
      pageNo: vehicleQuery.pageNo,
      pageSize: vehicleQuery.pageSize
    })
    vehicleList.value = res?.list || []
    vehicleTotal.value = res?.total || 0
  } finally {
    loadingVehicles.value = false
  }
}

function searchVehicles() {
  vehicleQuery.pageNo = 1
  loadVehicles()
}

function openVehicleDialog() {
  Object.assign(vehicleForm, { plateNo: '', personId: '', plateType: 0, plateColor: 0, vehicleType: 1, description: '' })
  vehicleDialog.visible = true
}

async function searchOwners(keyword) {
  if (!keyword) {
    ownerOptions.value = []
    return
  }
  loadingOwners.value = true
  try {
    const res = await accessApi.persons({ personName: keyword, pageNo: 1, pageSize: 20 })
    ownerOptions.value = res?.list || []
  } finally {
    loadingOwners.value = false
  }
}

async function submitVehicle() {
  if (!vehicleForm.plateNo.trim()) {
    ElMessage.warning('请输入车牌号')
    return
  }
  savingVehicle.value = true
  try {
    await parkingApi.addVehicle({ ...vehicleForm, plateNo: vehicleForm.plateNo.trim().toUpperCase() })
    ElMessage.success('已登记至海康车辆库')
    vehicleDialog.visible = false
    loadVehicles()
  } finally {
    savingVehicle.value = false
  }
}

async function removeVehicle(vehicleId) {
  await parkingApi.deleteVehicle(vehicleId)
  ElMessage.success('已删除')
  loadVehicles()
}

async function loadLedger() {
  loadingLedger.value = true
  try {
    const res = await deviceApi.page({ ...ledgerQuery, category: '停车' })
    ledgerList.value = res?.records || []
    ledgerTotal.value = res?.total || 0
  } finally {
    loadingLedger.value = false
  }
}

function openLedgerDialog(row) {
  ledgerDialog.visible = true
  ledgerDialog.title = row ? '编辑停车设备' : '新增停车设备'
  if (row) Object.assign(ledgerForm, row)
  else Object.assign(ledgerForm, { id: null, code: '', name: '', category: '停车', vendor: '海康威视', location: '', status: 1 })
}

async function submitLedger() {
  if (!ledgerForm.code.trim() || !ledgerForm.name.trim()) {
    ElMessage.warning('请填写设备编号和名称')
    return
  }
  ledgerForm.category = '停车'
  if (ledgerForm.id) await deviceApi.update(ledgerForm)
  else await deviceApi.add(ledgerForm)
  ElMessage.success('保存成功')
  ledgerDialog.visible = false
  loadLedger()
}

async function removeLedger(id) {
  await deviceApi.remove(id)
  ElMessage.success('删除成功')
  loadLedger()
}

function onTabChange(name) {
  if (name === 'inPark') loadInPark()
  if (name === 'cross') loadCross()
  if (name === 'vehicles') loadVehicles()
  if (name === 'ledger') loadLedger()
}

async function reloadAll() {
  await loadOverview()
  onTabChange(activeTab.value)
}

onMounted(loadOverview)
</script>

<style scoped>
.parking-center {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.page-title {
  margin: 0 0 6px;
  font-size: 18px;
  font-weight: 600;
}
.header-sub {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.sub-tip {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.stat-card {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 14px 16px;
}
.stat-label {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
}
.stat-value {
  margin-top: 6px;
  font-size: 24px;
  font-weight: 700;
}
.stat-value.is-primary { color: #2563eb; }
.stat-value.is-success { color: #16a34a; }
.stat-value.is-warn { color: #d97706; }

.empty-panel {
  background: var(--el-bg-color, #fff);
  border: 1px dashed var(--el-border-color, #cbd5e1);
  border-radius: 10px;
  padding: 36px 20px;
  text-align: center;
}
.empty-panel__title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 8px;
}
.empty-panel__desc {
  font-size: 13px;
  color: var(--text-secondary, #64748b);
  max-width: 640px;
  margin: 0 auto;
  line-height: 1.7;
}
.park-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 12px;
}
.park-card {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.park-card__title {
  font-weight: 600;
  font-size: 15px;
}
.park-card__nums {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
}
.section-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 10px;
}
.roadway-box {
  margin-top: 14px;
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 12px 16px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.roadway-box__label {
  font-size: 13px;
  font-weight: 500;
}
.filter-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.pager {
  margin-top: 14px;
  justify-content: flex-end;
}
.muted {
  color: #94a3b8;
}

@media (max-width: 768px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
