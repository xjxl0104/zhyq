<template>
  <div class="page-container access-center">
    <!-- 顶部标题与状态 -->
    <div class="page-header">
      <div>
        <h3 class="page-title">智慧物联 · 门禁梯控中心</h3>
        <div class="header-sub">
          <el-tag :type="overview.configured ? 'success' : 'warning'" size="small" effect="plain">
            {{ overview.configured ? `已接入海康平台：${overview.apiUrl}` : '待配置海康 OpenAPI 凭据' }}
          </el-tag>
          <span class="sub-tip">实时接入海康人脸门禁与电梯控制器，支持在线监测、实时通行审计与管理员远程开门</span>
        </div>
      </div>
      <div class="header-actions">
        <el-button :loading="syncing" :disabled="!overview.configured" @click="syncToLedger">同步门禁台账</el-button>
        <el-button type="primary" plain :loading="loadingOverview" @click="reloadAll">刷新</el-button>
      </div>
    </div>

    <el-alert
      v-if="loaded && !overview.configured"
      title="尚未配置海康 iSecure Center OpenAPI 凭据"
      type="warning"
      show-icon
      :closable="false"
      style="margin-bottom: 12px"
    >
      请先在「智能安防」右上角完成海康平台「接入配置」，保存后本页自动拉取门禁、梯控与人员数据。
    </el-alert>

    <!-- 统计卡片 -->
    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-label">门禁 / 梯控读卡点</div>
        <div class="stat-value">{{ overview.doorTotal }}</div>
        <div class="stat-sub">在线 {{ overview.onlineCount }} · 离线 {{ overview.offlineCount }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">梯控主机（DS-K2210）</div>
        <div class="stat-value is-success">{{ overview.elevatorTotal }}</div>
        <div class="stat-sub">受控楼层通道 {{ overview.floorTotal }} 个</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">在线门禁终端</div>
        <div class="stat-value is-success">{{ overview.onlineCount }}</div>
        <div class="stat-sub">离线 {{ overview.offlineCount }} 台</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">海康园区人员库</div>
        <div class="stat-value is-primary">{{ overview.personTotal }}</div>
        <div class="stat-sub">已同步人脸/卡权限人员</div>
      </div>
    </div>

    <el-tabs v-model="activeTab" @tab-change="onTabChange">
      <!-- Tab 1: 门禁与梯控点 -->
      <el-tab-pane label="门禁与梯控点" name="doors">
        <div class="filter-bar">
          <el-input
            v-model="doorKeyword"
            placeholder="搜索门禁/梯控名称（如：物业办公室、大门、电梯）"
            clearable
            style="width: 300px"
            @keyup.enter="loadDoors"
            @clear="loadDoors"
          />
          <el-button type="primary" :loading="loadingDoors" @click="loadDoors">查询</el-button>
        </div>

        <div v-loading="loadingDoors" class="door-grid">
          <div v-if="!doorList.length" class="empty-tip">
            {{ overview.configured ? '暂无匹配的门禁/梯控点' : '请先完成海康平台接入配置' }}
          </div>
          <div v-for="door in doorList" :key="door.indexCode" class="door-card">
            <div class="door-card__top">
              <div class="door-name-wrap">
                <span class="status-dot" :class="door.online === 1 ? 'is-online' : 'is-offline'" />
                <span class="door-name" :title="door.name">{{ door.name }}</span>
              </div>
              <el-tag :type="doorStateTagType(door.doorState)" size="small" effect="light">
                {{ door.doorStateLabel }}
              </el-tag>
            </div>
            <div class="door-meta">
              <div>区域：{{ door.regionPathName || door.regionName || '未分区' }}</div>
              <div v-if="door.deviceType || door.deviceIp">
                终端：{{ door.deviceType || '门禁控制器' }}
                <span v-if="door.deviceIp">（{{ door.deviceIp }}）</span>
              </div>
              <div>连接状态：{{ door.onlineLabel }}</div>
            </div>
            <div class="door-actions">
              <el-button
                type="primary"
                size="small"
                :loading="controllingCode === door.indexCode"
                :disabled="door.online === 0"
                @click="confirmControl(door, 2, '远程开门')"
              >
                一键开门
              </el-button>
              <el-dropdown trigger="click" @command="(cmd) => onDoorMenuCmd(door, cmd)">
                <el-button size="small" plain :disabled="door.online === 0">更多控制</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item :command="0">设为常开</el-dropdown-item>
                    <el-dropdown-item :command="1">远程关门</el-dropdown-item>
                    <el-dropdown-item :command="3">设为常闭</el-dropdown-item>
                    <el-dropdown-item divided command="events">查看此门通行记录</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 2: 梯控主机与楼层 -->
      <el-tab-pane label="梯控主机与楼层" name="elevators">
        <div class="filter-bar">
          <el-input
            v-model="elevatorKeyword"
            placeholder="搜索电梯名称（如：电梯1、电梯12）"
            clearable
            style="width: 260px"
            @keyup.enter="loadElevators"
            @clear="loadElevators"
          />
          <el-button type="primary" :loading="loadingElevators" @click="loadElevators">查询</el-button>
          <span class="sub-tip">共 {{ elevatorList.length }} 台梯控主机，{{ elevatorFloorTotal }} 个受控楼层通道</span>
        </div>

        <div v-loading="loadingElevators" class="door-grid">
          <div v-if="!elevatorList.length" class="empty-tip">
            {{ overview.configured ? '暂无匹配的梯控主机' : '请先完成海康平台接入配置' }}
          </div>
          <div v-for="el in elevatorList" :key="el.indexCode" class="door-card">
            <div class="door-card__top">
              <div class="door-name-wrap">
                <span class="status-dot" :class="el.online === 1 ? 'is-online' : 'is-offline'" />
                <span class="door-name">{{ el.name }}</span>
              </div>
              <el-tag :type="el.online === 1 ? 'success' : 'info'" size="small" effect="light">
                {{ el.onlineLabel }}
              </el-tag>
            </div>
            <div class="door-meta">
              <div>型号：{{ el.deviceModel || 'DS-K2210' }} <span v-if="el.ip">（{{ el.ip }}）</span></div>
              <div>区域：{{ el.regionPathName || '梯控' }}</div>
              <div>受控楼层（{{ el.floorCount }} 层）：</div>
            </div>
            <div class="floor-tags">
              <el-tag v-for="fl in el.floors" :key="fl.indexCode" size="small" type="primary" effect="plain">
                {{ fl.name }}
              </el-tag>
              <span v-if="!el.floors?.length" class="muted">暂无楼层通道</span>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 3: 实时通行记录 -->
      <el-tab-pane label="实时通行记录" name="events">
        <div class="filter-bar">
          <el-select
            v-model="eventQuery.doorIndexCode"
            placeholder="全部门禁/梯控"
            clearable
            filterable
            style="width: 210px"
          >
            <el-option v-for="d in doorList" :key="d.indexCode" :label="d.name" :value="d.indexCode" />
          </el-select>
          <el-input
            v-model="eventQuery.personName"
            placeholder="按人员姓名搜索"
            clearable
            style="width: 170px"
            @keyup.enter="searchEvents"
          />
          <el-date-picker
            v-model="eventQuery.timeRange"
            type="datetimerange"
            range-separator="至"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            style="width: 340px"
          />
          <el-button type="primary" :loading="loadingEvents" @click="searchEvents">查询</el-button>
          <el-button @click="resetEvents">重置</el-button>
        </div>

        <div class="table-card">
          <el-table :data="eventList" v-loading="loadingEvents" border stripe>
            <el-table-column label="通行时间" width="175">
              <template #default="{ row }">{{ formatIsoTime(row.eventTime) }}</template>
            </el-table-column>
            <el-table-column prop="personName" label="人员姓名" min-width="110">
              <template #default="{ row }">{{ row.personName || '-' }}</template>
            </el-table-column>
            <el-table-column prop="orgName" label="所属企业 / 部门" min-width="190" show-overflow-tooltip />
            <el-table-column prop="doorName" label="门禁 / 梯控点" min-width="150" show-overflow-tooltip />
            <el-table-column label="认证方式" width="140">
              <template #default="{ row }">
                <el-tag :type="eventTagType(row.eventLabel)" size="small">{{ row.eventLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="inAndOutLabel" label="方向" width="70" align="center" />
            <el-table-column prop="cardNo" label="卡号" width="120" show-overflow-tooltip />
            <el-table-column label="抓拍图" width="95" fixed="right" align="center">
              <template #default="{ row }">
                <el-button
                  v-if="row.picUri && row.svrIndexCode"
                  link
                  type="primary"
                  size="small"
                  @click="previewEventPicture(row)"
                >
                  查看抓拍
                </el-button>
                <span v-else class="muted">-</span>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="eventTotal"
            v-model:current-page="eventQuery.pageNo"
            v-model:page-size="eventQuery.pageSize"
            :page-sizes="[20, 50, 100]"
            @change="loadEvents"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 3: 海康人员库 -->
      <el-tab-pane label="海康人员库" name="persons">
        <div class="filter-bar">
          <el-input
            v-model="personQuery.personName"
            placeholder="姓名"
            clearable
            style="width: 180px"
            @keyup.enter="searchPersons"
          />
          <el-input
            v-model="personQuery.phoneNo"
            placeholder="手机号"
            clearable
            style="width: 180px"
            @keyup.enter="searchPersons"
          />
          <el-button type="primary" :loading="loadingPersons" @click="searchPersons">查询</el-button>
          <el-button @click="resetPersons">重置</el-button>
        </div>

        <div class="table-card">
          <el-table :data="personList" v-loading="loadingPersons" border stripe>
            <el-table-column prop="personName" label="姓名" min-width="110" />
            <el-table-column prop="jobNo" label="工号 / 标识" min-width="120" show-overflow-tooltip />
            <el-table-column prop="phoneNo" label="手机号" width="135" />
            <el-table-column prop="orgPathName" label="所属组织 / 企业" min-width="220" show-overflow-tooltip>
              <template #default="{ row }">{{ row.orgPathName || row.orgName || '-' }}</template>
            </el-table-column>
            <el-table-column label="已录人脸" width="95" align="center">
              <template #default="{ row }">
                <el-tag :type="row.faceNum > 0 ? 'success' : 'info'" size="small">
                  {{ row.faceNum > 0 ? `${row.faceNum} 张` : '未录入' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="登记时间" width="170">
              <template #default="{ row }">{{ formatIsoTime(row.createTime) }}</template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="personTotal"
            v-model:current-page="personQuery.pageNo"
            v-model:page-size="personQuery.pageSize"
            :page-sizes="[20, 50, 100]"
            @change="loadPersons"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 4: 本地门禁台账 -->
      <el-tab-pane label="本地门禁台账" name="ledger">
        <div class="filter-bar">
          <el-button type="success" plain :loading="syncing" :disabled="!overview.configured" @click="syncToLedger">
            从海康平台同步门禁台账
          </el-button>
        </div>
        <div class="table-card">
          <el-table :data="ledgerList" v-loading="loadingLedger" border stripe>
            <el-table-column type="index" label="序号" width="65" />
            <el-table-column prop="code" label="门禁点编码" min-width="200" show-overflow-tooltip />
            <el-table-column prop="name" label="门禁名称" min-width="160" />
            <el-table-column prop="vendor" label="厂商" width="110" />
            <el-table-column prop="location" label="区域位置" min-width="180" show-overflow-tooltip />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
                  {{ row.status === 1 ? '在线' : '离线' }}
                </el-tag>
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
            :page-sizes="[20, 50]"
            @change="loadLedger"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 抓拍图弹窗 -->
    <el-dialog v-model="picDialog.visible" :title="picDialog.title" width="440px" @closed="revokePicUrl">
      <div v-loading="picDialog.loading" class="pic-box">
        <img v-if="picDialog.url" :src="picDialog.url" alt="抓拍图" class="pic-img" />
        <div v-else-if="picDialog.error" class="pic-error">{{ picDialog.error }}</div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { accessApi, deviceApi } from '@/api/iot'

const activeTab = ref('doors')
const loaded = ref(false)
const loadingOverview = ref(false)
const overview = reactive({
  configured: false,
  apiUrl: '',
  doorTotal: 0,
  onlineCount: 0,
  offlineCount: 0,
  personTotal: 0,
  elevatorTotal: 0,
  floorTotal: 0
})

const doorKeyword = ref('')
const loadingDoors = ref(false)
const doorList = ref([])
const controllingCode = ref('')
const syncing = ref(false)

const elevatorKeyword = ref('')
const loadingElevators = ref(false)
const elevatorList = ref([])
const elevatorFloorTotal = ref(0)

const now = new Date()
const sevenDaysAgo = new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000)
const loadingEvents = ref(false)
const eventList = ref([])
const eventTotal = ref(0)
const eventQuery = reactive({
  doorIndexCode: '',
  personName: '',
  timeRange: [sevenDaysAgo, now],
  pageNo: 1,
  pageSize: 20
})

const loadingPersons = ref(false)
const personList = ref([])
const personTotal = ref(0)
const personQuery = reactive({
  personName: '',
  phoneNo: '',
  pageNo: 1,
  pageSize: 20
})

const loadingLedger = ref(false)
const ledgerList = ref([])
const ledgerTotal = ref(0)
const ledgerQuery = reactive({ pageNo: 1, pageSize: 20 })

const picDialog = reactive({ visible: false, title: '通行抓拍', loading: false, url: '', error: '' })

function toHikIso(dateVal) {
  if (!dateVal) return undefined
  const d = dateVal instanceof Date ? dateVal : new Date(dateVal)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}+08:00`
}

function formatIsoTime(raw) {
  if (!raw) return '-'
  return String(raw).replace('T', ' ').replace(/(\.\d+)?([+-]\d{2}:\d{2}|Z)$/, '')
}

function doorStateTagType(state) {
  if (state === 1 || state === 0) return 'success'
  if (state === 3) return 'danger'
  return 'info'
}

function eventTagType(label) {
  if (!label) return 'info'
  if (label.includes('失败')) return 'danger'
  if (label.includes('通过') || label.includes('开门')) return 'success'
  return 'info'
}

async function loadOverview() {
  loadingOverview.value = true
  try {
    const res = await accessApi.overview()
    Object.assign(overview, res || {})
  } finally {
    loadingOverview.value = false
    loaded.value = true
  }
}

async function loadDoors() {
  if (!overview.configured) {
    doorList.value = []
    return
  }
  loadingDoors.value = true
  try {
    const res = await accessApi.doors({ keyword: doorKeyword.value || undefined, pageNo: 1, pageSize: 200 })
    doorList.value = res?.list || []
  } finally {
    loadingDoors.value = false
  }
}

async function loadElevators() {
  if (!overview.configured) {
    elevatorList.value = []
    elevatorFloorTotal.value = 0
    return
  }
  loadingElevators.value = true
  try {
    const res = await accessApi.elevators({ keyword: elevatorKeyword.value || undefined })
    elevatorList.value = res?.list || []
    elevatorFloorTotal.value = res?.floorTotal || 0
  } finally {
    loadingElevators.value = false
  }
}

async function confirmControl(door, controlType, actionLabel) {
  try {
    await ElMessageBox.confirm(
      `确认对「${door.name}」执行【${actionLabel}】操作？该操作会实时下发至现场门禁设备并记录审计日志。`,
      '远程门禁控制确认',
      { confirmButtonText: '确认执行', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  controllingCode.value = door.indexCode
  try {
    const res = await accessApi.controlDoor({ doorIndexCode: door.indexCode, controlType })
    ElMessage.success(res?.message || `${door.name}：${actionLabel}指令已下发`)
    await loadDoors()
  } finally {
    controllingCode.value = ''
  }
}

function onDoorMenuCmd(door, cmd) {
  if (cmd === 'events') {
    eventQuery.doorIndexCode = door.indexCode
    eventQuery.pageNo = 1
    activeTab.value = 'events'
    loadEvents()
    return
  }
  const labels = { 0: '设为常开', 1: '远程关门', 2: '远程开门', 3: '设为常闭' }
  confirmControl(door, Number(cmd), labels[cmd] || '远程控制')
}

async function loadEvents() {
  if (!overview.configured) {
    eventList.value = []
    eventTotal.value = 0
    return
  }
  loadingEvents.value = true
  try {
    const range = eventQuery.timeRange || []
    const res = await accessApi.events({
      doorIndexCode: eventQuery.doorIndexCode || undefined,
      personName: eventQuery.personName || undefined,
      startTime: range[0] ? toHikIso(range[0]) : undefined,
      endTime: range[1] ? toHikIso(range[1]) : undefined,
      pageNo: eventQuery.pageNo,
      pageSize: eventQuery.pageSize
    })
    eventList.value = res?.list || []
    eventTotal.value = res?.total || 0
  } finally {
    loadingEvents.value = false
  }
}

function searchEvents() {
  eventQuery.pageNo = 1
  loadEvents()
}

function resetEvents() {
  const n = new Date()
  Object.assign(eventQuery, {
    doorIndexCode: '',
    personName: '',
    timeRange: [new Date(n.getTime() - 7 * 24 * 60 * 60 * 1000), n],
    pageNo: 1
  })
  loadEvents()
}

function revokePicUrl() {
  if (picDialog.url) {
    URL.revokeObjectURL(picDialog.url)
    picDialog.url = ''
  }
}

async function previewEventPicture(row) {
  revokePicUrl()
  picDialog.title = `${row.personName || '访客/人员'} · ${row.doorName || '门禁抓拍'}`
  picDialog.error = ''
  picDialog.loading = true
  picDialog.visible = true
  try {
    const resp = await accessApi.eventPictureBlob({ svrIndexCode: row.svrIndexCode, picUri: row.picUri })
    const blob = resp?.data
    if (!blob || (blob.type && blob.type.includes('json'))) {
      let msg = '抓拍图片暂不可访问（园区图片服务端口可能未映射至公网）'
      try {
        const parsed = JSON.parse(await blob.text())
        if (parsed?.message) msg = parsed.message
      } catch { /* ignore */ }
      picDialog.error = msg
    } else {
      picDialog.url = URL.createObjectURL(blob)
    }
  } catch (e) {
    picDialog.error = e?.message || '抓拍图片加载失败（园区图片服务端口可能未映射至公网）'
  } finally {
    picDialog.loading = false
  }
}

async function loadPersons() {
  if (!overview.configured) {
    personList.value = []
    personTotal.value = 0
    return
  }
  loadingPersons.value = true
  try {
    const res = await accessApi.persons({
      personName: personQuery.personName || undefined,
      phoneNo: personQuery.phoneNo || undefined,
      pageNo: personQuery.pageNo,
      pageSize: personQuery.pageSize
    })
    personList.value = res?.list || []
    personTotal.value = res?.total || 0
  } finally {
    loadingPersons.value = false
  }
}

function searchPersons() {
  personQuery.pageNo = 1
  loadPersons()
}

function resetPersons() {
  Object.assign(personQuery, { personName: '', phoneNo: '', pageNo: 1 })
  loadPersons()
}

async function loadLedger() {
  loadingLedger.value = true
  try {
    const res = await deviceApi.page({ ...ledgerQuery, category: '门禁' })
    ledgerList.value = res?.records || []
    ledgerTotal.value = res?.total || 0
  } finally {
    loadingLedger.value = false
  }
}

async function syncToLedger() {
  syncing.value = true
  try {
    const res = await accessApi.sync({})
    ElMessage.success(`同步完成：新增 ${res?.created || 0} 个，更新 ${res?.updated || 0} 个`)
    await loadLedger()
  } finally {
    syncing.value = false
  }
}

function onTabChange(name) {
  if (name === 'elevators' && !elevatorList.value.length && overview.configured) loadElevators()
  if (name === 'events' && !eventList.value.length && overview.configured) loadEvents()
  if (name === 'persons' && !personList.value.length && overview.configured) loadPersons()
  if (name === 'ledger') loadLedger()
}

async function reloadAll() {
  await loadOverview()
  if (overview.configured) {
    await loadDoors()
    if (activeTab.value === 'elevators') await loadElevators()
    if (activeTab.value === 'events') await loadEvents()
    if (activeTab.value === 'persons') await loadPersons()
  }
  if (activeTab.value === 'ledger') await loadLedger()
}

onMounted(reloadAll)
onUnmounted(revokePicUrl)
</script>

<style scoped>
.access-center {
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
.header-actions {
  display: flex;
  gap: 8px;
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
  color: var(--el-text-color-primary, #0f172a);
}
.stat-value.is-success { color: #16a34a; }
.stat-value.is-danger { color: #dc2626; }
.stat-value.is-primary { color: #2563eb; }
.stat-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-secondary, #64748b);
}
.floor-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding-top: 6px;
  border-top: 1px solid var(--el-border-color-extra-light, #f1f5f9);
}

.filter-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.door-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 12px;
  min-height: 120px;
}
.door-card {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 10px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  transition: box-shadow 0.2s ease, border-color 0.2s ease;
}
.door-card:hover {
  border-color: #93c5fd;
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.08);
}
.door-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.door-name-wrap {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.status-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  flex-shrink: 0;
}
.status-dot.is-online { background: #16a34a; }
.status-dot.is-offline { background: #94a3b8; }
.door-name {
  font-weight: 600;
  font-size: 14px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.door-meta {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
  display: flex;
  flex-direction: column;
  gap: 4px;
  line-height: 1.5;
}
.door-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: auto;
  padding-top: 6px;
  border-top: 1px solid var(--el-border-color-extra-light, #f1f5f9);
}
.empty-tip {
  grid-column: 1 / -1;
  text-align: center;
  color: #94a3b8;
  padding: 40px 12px;
  font-size: 13px;
}
.pager {
  margin-top: 14px;
  justify-content: flex-end;
}
.muted {
  color: #94a3b8;
}
.pic-box {
  min-height: 220px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.pic-img {
  max-width: 100%;
  max-height: 360px;
  border-radius: 8px;
}
.pic-error {
  color: #64748b;
  font-size: 13px;
  text-align: center;
  line-height: 1.6;
  padding: 16px;
}

@media (max-width: 768px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
