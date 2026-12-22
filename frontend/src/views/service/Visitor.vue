<template>
  <div class="page-container visitor-page">
    <!-- 顶部栏 -->
    <div class="page-header">
      <div>
        <h3 class="page-title">物业服务 · 访客预约管理</h3>
        <div class="header-sub">
          <el-tag :type="hikStatus.configured ? 'success' : 'warning'" size="small" effect="plain">
            {{ hikStatus.configured ? `已双向对接海康访客平台（${hikStatus.privilegeGroups.length} 个权限组）` : '未配置海康凭据（仅本地预约）' }}
          </el-tag>
          <span class="sub-tip">审批通过自动下发海康门禁/梯控权限，并实时同步海康预约与来访记录</span>
        </div>
      </div>
      <div class="header-actions">
        <el-button type="primary" :disabled="!hikStatus.configured" @click="openHikDialog">
          发起海康访客预约
        </el-button>
        <el-button plain @click="reloadActive">刷新</el-button>
      </div>
    </div>

    <el-tabs v-model="activeTab" @tab-change="onTabChange">
      <!-- Tab 1: 本地访客预约（含审批自动下发海康） -->
      <el-tab-pane label="园区访客预约" name="local">
        <div class="search-bar">
          <el-form :inline="true" :model="query">
            <el-form-item label="状态">
              <el-select v-model="query.status" placeholder="全部" clearable style="width: 140px">
                <el-option v-for="(label, val) in statusMap" :key="val" :label="label" :value="Number(val)" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="load"><el-icon><Search /></el-icon>查询</el-button>
              <el-button @click="reset">重置</el-button>
            </el-form-item>
          </el-form>
        </div>

        <div class="table-card">
          <div class="toolbar">
            <el-button type="primary" @click="openDialog()"><el-icon><Plus /></el-icon>新增预约</el-button>
          </div>
          <el-table :data="list" v-loading="loading" border stripe>
            <el-table-column type="index" label="序号" width="65" />
            <el-table-column prop="visitorName" label="访客姓名" min-width="110" />
            <el-table-column prop="phone" label="手机号" min-width="125" />
            <el-table-column prop="host" label="受访人" min-width="110" />
            <el-table-column prop="visitTime" label="来访时间" width="165" />
            <el-table-column prop="reason" label="事由" min-width="130" show-overflow-tooltip />
            <el-table-column prop="plateNo" label="车牌" min-width="105" />
            <el-table-column label="海康下发" width="115" align="center">
              <template #default="{ row }">
                <el-button v-if="row.qrCode" link type="success" size="small" @click="showPassModal({ visitorName: row.visitorName, qrCode: row.qrCode, visitStartTime: row.visitTime })">
                  已下发 · 通行码
                </el-button>
                <el-tag v-else type="info" size="small" effect="plain">未下发</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="95">
              <template #default="{ row }">
                <el-tag :type="statusTagType(row.status)" size="small">{{ statusMap[row.status] || '未知' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="250" fixed="right">
              <template #default="{ row }">
                <el-button link type="success" :disabled="row.status !== 1" @click="approve(row)">审批并下发</el-button>
                <el-button
                  v-if="hikStatus.configured && !row.qrCode && row.status === 2"
                  link
                  type="warning"
                  @click="syncToHik(row)"
                >
                  补推海康
                </el-button>
                <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
                <el-popconfirm title="确认删除?" @confirm="remove(row.id)">
                  <template #reference><el-button link type="danger">删除</el-button></template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="total"
            v-model:current-page="query.pageNo"
            v-model:page-size="query.pageSize"
            :page-sizes="[10, 20, 50]"
            @change="load"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 2: 海康实时预约记录 -->
      <el-tab-pane label="海康预约记录" name="hikAppointments">
        <div class="filter-bar">
          <el-input v-model="hikApptQuery.visitorName" placeholder="访客姓名" clearable style="width: 170px" @keyup.enter="searchHikAppt" />
          <el-input v-model="hikApptQuery.phoneNo" placeholder="手机号" clearable style="width: 170px" @keyup.enter="searchHikAppt" />
          <el-button type="primary" :loading="loadingHikAppt" @click="searchHikAppt">查询</el-button>
          <el-button type="success" plain :disabled="!hikStatus.configured" @click="openHikDialog">新增海康预约</el-button>
        </div>

        <div class="table-card">
          <el-table :data="hikApptList" v-loading="loadingHikAppt" border stripe>
            <el-table-column prop="visitorName" label="访客姓名" min-width="105" />
            <el-table-column prop="phoneNo" label="手机号" width="125" />
            <el-table-column prop="receptionistName" label="受访人" min-width="105" />
            <el-table-column prop="visitPurpose" label="来访事由" min-width="130" show-overflow-tooltip />
            <el-table-column prop="plateNo" label="车牌" width="105">
              <template #default="{ row }">{{ row.plateNo || '-' }}</template>
            </el-table-column>
            <el-table-column label="来访时段" min-width="250">
              <template #default="{ row }">
                {{ formatIso(row.visitStartTime) }} ~ {{ formatIso(row.visitEndTime) }}
              </template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag :type="hikStatusTagType(row.visitorStatus)" size="small">{{ row.visitorStatusLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="160" fixed="right">
              <template #default="{ row }">
                <el-button v-if="row.qrCode || row.verificationCode" link type="primary" @click="showPassModal(row)">
                  通行码
                </el-button>
                <el-popconfirm
                  v-if="row.orderId && (row.visitorStatus === 1 || row.visitorStatus === 4)"
                  title="确认撤销该海康访客预约？"
                  @confirm="cancelHikAppt(row.orderId)"
                >
                  <template #reference><el-button link type="danger">取消预约</el-button></template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="hikApptTotal"
            v-model:current-page="hikApptQuery.pageNo"
            v-model:page-size="hikApptQuery.pageSize"
            :page-sizes="[10, 20, 50]"
            @change="loadHikAppt"
          />
        </div>
      </el-tab-pane>

      <!-- Tab 3: 海康在访 / 来访记录 -->
      <el-tab-pane label="在访 / 来访记录" name="hikVisiting">
        <div class="filter-bar">
          <el-input v-model="hikVisitQuery.visitorName" placeholder="访客姓名" clearable style="width: 170px" @keyup.enter="searchHikVisit" />
          <el-input v-model="hikVisitQuery.phoneNo" placeholder="手机号" clearable style="width: 170px" @keyup.enter="searchHikVisit" />
          <el-button type="primary" :loading="loadingHikVisit" @click="searchHikVisit">查询</el-button>
        </div>

        <div class="table-card">
          <el-table :data="hikVisitList" v-loading="loadingHikVisit" border stripe>
            <el-table-column prop="visitorName" label="访客姓名" min-width="105" />
            <el-table-column prop="phoneNo" label="手机号" width="125" />
            <el-table-column prop="receptionistName" label="受访人" min-width="105" />
            <el-table-column prop="visitPurpose" label="事由" min-width="130" show-overflow-tooltip />
            <el-table-column prop="verificationCode" label="核验码" width="100" />
            <el-table-column label="实际入园" width="165">
              <template #default="{ row }">{{ formatIso(row.visitStartTime) }}</template>
            </el-table-column>
            <el-table-column label="实际离园" width="165">
              <template #default="{ row }">{{ formatIso(row.visitEndTime) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="105">
              <template #default="{ row }">
                <el-tag :type="hikStatusTagType(row.visitorStatus)" size="small">{{ row.visitorStatusLabel }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="通行码" width="90" fixed="right">
              <template #default="{ row }">
                <el-button v-if="row.qrCode || row.verificationCode" link type="primary" @click="showPassModal(row)">查看</el-button>
                <span v-else>-</span>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination
            class="pager"
            background
            layout="total, prev, pager, next, sizes"
            :total="hikVisitTotal"
            v-model:current-page="hikVisitQuery.pageNo"
            v-model:page-size="hikVisitQuery.pageSize"
            :page-sizes="[10, 20, 50]"
            @change="loadHikVisit"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 本地预约表单弹窗 -->
    <el-dialog v-model="dialog.visible" :title="dialog.title" width="520px">
      <el-form :model="form" label-width="90px" ref="formRef" :rules="rules">
        <el-form-item label="访客姓名" prop="visitorName"><el-input v-model="form.visitorName" /></el-form-item>
        <el-form-item label="手机号"><el-input v-model="form.phone" placeholder="填写手机号可在审批时自动下发海康门禁" /></el-form-item>
        <el-form-item label="受访人">
          <el-select
            v-model="form.host"
            filterable
            remote
            allow-create
            default-first-option
            clearable
            placeholder="输入受访人姓名（支持海康人员库联想）"
            :remote-method="searchReceptionists"
            :loading="loadingReceptionists"
            style="width: 100%"
          >
            <el-option
              v-for="p in receptionistOptions"
              :key="p.personId"
              :label="`${p.personName}${p.orgName ? ' · ' + p.orgName : ''}`"
              :value="p.personName"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="来访时间">
          <el-date-picker v-model="form.visitTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
        </el-form-item>
        <el-form-item label="事由"><el-input v-model="form.reason" /></el-form-item>
        <el-form-item label="车牌"><el-input v-model="form.plateNo" /></el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option v-for="(label, val) in statusMap" :key="val" :label="label" :value="Number(val)" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" @click="submit">确定</el-button>
      </template>
    </el-dialog>

    <!-- 直接发起海康访客预约弹窗 -->
    <el-dialog v-model="hikDialog.visible" title="发起海康访客预约（自动下发门禁/梯控权限）" width="540px">
      <el-form :model="hikForm" label-width="100px">
        <el-form-item label="访客姓名" required><el-input v-model="hikForm.visitorName" placeholder="请输入访客真实姓名" /></el-form-item>
        <el-form-item label="手机号" required><el-input v-model="hikForm.phoneNo" placeholder="11 位手机号" /></el-form-item>
        <el-form-item label="性别">
          <el-radio-group v-model="hikForm.gender">
            <el-radio :value="1">男</el-radio>
            <el-radio :value="2">女</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="受访人" required>
          <el-select
            v-model="hikForm.receptionistId"
            filterable
            remote
            reserve-keyword
            placeholder="输入园区员工姓名搜索海康人员库"
            :remote-method="searchReceptionists"
            :loading="loadingReceptionists"
            style="width: 100%"
            @change="onSelectHikReceptionist"
          >
            <el-option
              v-for="p in receptionistOptions"
              :key="p.personId"
              :label="`${p.personName}${p.orgName ? ' · ' + p.orgName : ''}`"
              :value="p.personId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="通行权限组">
          <el-select v-model="hikForm.privilegeGroupIds" multiple placeholder="默认使用海康访客权限组" style="width: 100%">
            <el-option
              v-for="g in hikStatus.privilegeGroups"
              :key="g.privilegeGroupId"
              :label="g.privilegeGroupName"
              :value="g.privilegeGroupId"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="来访时段" required>
          <el-date-picker
            v-model="hikForm.timeRange"
            type="datetimerange"
            value-format="YYYY-MM-DD HH:mm:ss"
            range-separator="至"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="车牌号"><el-input v-model="hikForm.plateNo" placeholder="选填，如：粤A88888" /></el-form-item>
        <el-form-item label="来访事由"><el-input v-model="hikForm.visitPurpose" placeholder="如：客户拜访 / 商务洽谈" /></el-form-item>
        <el-form-item label="同步本地台账">
          <el-switch v-model="hikForm.saveLocal" active-text="同时写入园区本地预约列表" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="hikDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="submittingHik" @click="submitHikAppointment">立即下发海康</el-button>
      </template>
    </el-dialog>

    <!-- 通行凭证弹窗 -->
    <el-dialog v-model="passDialog.visible" title="访客通行凭证（海康门禁 / 梯控）" width="440px">
      <div class="pass-card">
        <div class="pass-row"><span>访客姓名：</span><strong>{{ passDialog.visitorName || '-' }}</strong></div>
        <div class="pass-row" v-if="passDialog.visitStartTime"><span>有效时段：</span><span>{{ formatIso(passDialog.visitStartTime) }}{{ passDialog.visitEndTime ? ' ~ ' + formatIso(passDialog.visitEndTime) : '' }}</span></div>
        <div class="pass-row" v-if="passDialog.verificationCode">
          <span>核验码：</span>
          <el-tag type="success" size="large">{{ passDialog.verificationCode }}</el-tag>
        </div>
        <div v-if="passDialog.qrCode" class="qr-box">
          <div class="qr-label">海康动态二维码内容（门禁扫码 / 转发访客）：</div>
          <el-input type="textarea" :rows="3" :model-value="passDialog.qrCode" readonly />
          <el-button size="small" type="primary" plain style="margin-top: 8px" @click="copyQr">复制二维码内容</el-button>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { visitorApi } from '@/api/service'

const statusMap = { 1: '待审批', 2: '已通过', 3: '已到场', 4: '已离场', 5: '已失效' }

function statusTagType(status) {
  const map = { 1: 'warning', 2: 'primary', 3: 'success', 4: 'info', 5: 'danger' }
  return map[status] || 'info'
}

function hikStatusTagType(status) {
  if (status === 1 || status === 2) return 'success'
  if (status === 4) return 'warning'
  if (status === 5 || status === 7 || status === 8) return 'danger'
  return 'info'
}

function formatIso(raw) {
  if (!raw) return '-'
  return String(raw).replace('T', ' ').replace(/(\.\d+)?([+-]\d{2}:\d{2}|Z)$/, '')
}

function formatLocal(d) {
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

const activeTab = ref('local')
const hikStatus = reactive({ configured: false, apiUrl: '', privilegeGroups: [] })

const loading = ref(false)
const list = ref([])
const total = ref(0)
const query = reactive({ pageNo: 1, pageSize: 10, status: null })

const loadingHikAppt = ref(false)
const hikApptList = ref([])
const hikApptTotal = ref(0)
const hikApptQuery = reactive({ visitorName: '', phoneNo: '', pageNo: 1, pageSize: 20 })

const loadingHikVisit = ref(false)
const hikVisitList = ref([])
const hikVisitTotal = ref(0)
const hikVisitQuery = reactive({ visitorName: '', phoneNo: '', pageNo: 1, pageSize: 20 })

const receptionistOptions = ref([])
const loadingReceptionists = ref(false)

const formRef = ref()
const dialog = reactive({ visible: false, title: '' })
const form = reactive({ id: null, visitorName: '', phone: '', host: '', visitTime: null, reason: '', plateNo: '', status: 1 })
const rules = {
  visitorName: [{ required: true, message: '请输入访客姓名', trigger: 'blur' }]
}

const hikDialog = reactive({ visible: false })
const submittingHik = ref(false)
const hikForm = reactive({
  visitorName: '',
  phoneNo: '',
  gender: 1,
  receptionistId: '',
  receptionistName: '',
  privilegeGroupIds: [],
  timeRange: [],
  plateNo: '',
  visitPurpose: '客户拜访',
  saveLocal: true
})

const passDialog = reactive({
  visible: false,
  visitorName: '',
  visitStartTime: '',
  visitEndTime: '',
  verificationCode: '',
  qrCode: ''
})

async function loadHikStatus() {
  try {
    const res = await visitorApi.hikStatus()
    Object.assign(hikStatus, res || {})
  } catch {
    hikStatus.configured = false
  }
}

async function searchReceptionists(keyword) {
  if (!hikStatus.configured) return
  loadingReceptionists.value = true
  try {
    const res = await visitorApi.hikReceptionists({ keyword: keyword || undefined, pageNo: 1, pageSize: 20 })
    receptionistOptions.value = res?.list || []
  } catch {
    receptionistOptions.value = []
  } finally {
    loadingReceptionists.value = false
  }
}

function onSelectHikReceptionist(personId) {
  const found = receptionistOptions.value.find((p) => p.personId === personId)
  hikForm.receptionistName = found ? found.personName : ''
}

async function load() {
  loading.value = true
  try {
    const res = await visitorApi.page(query)
    list.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

function reset() {
  Object.assign(query, { pageNo: 1, status: null })
  load()
}

async function approve(row) {
  const res = await visitorApi.approve(row.id, { syncToHikvision: true })
  if (res?.hikSynced) {
    ElMessage.success(res.message || '已通过并下发海康门禁权限')
    if (res.qrCode || res.verificationCode) {
      showPassModal({
        visitorName: row.visitorName,
        visitStartTime: row.visitTime,
        qrCode: res.qrCode,
        verificationCode: res.verificationCode
      })
    }
  } else if (res?.hikError) {
    ElMessage.warning(res.message)
  } else {
    ElMessage.success('已通过')
  }
  load()
}

async function syncToHik(row) {
  const res = await visitorApi.syncHik(row.id, {})
  ElMessage.success('已成功补推至海康平台')
  if (res?.qrCode || res?.verificationCode) {
    showPassModal({
      visitorName: row.visitorName,
      visitStartTime: row.visitTime,
      qrCode: res.qrCode,
      verificationCode: res.verificationCode
    })
  }
  load()
}

function openDialog(row) {
  dialog.visible = true
  dialog.title = row ? '编辑预约' : '新增预约'
  if (row) Object.assign(form, row)
  else Object.assign(form, { id: null, visitorName: '', phone: '', host: '', visitTime: null, reason: '', plateNo: '', status: 1 })
}

async function submit() {
  await formRef.value.validate()
  if (form.id) await visitorApi.update(form)
  else await visitorApi.add(form)
  ElMessage.success('保存成功')
  dialog.visible = false
  load()
}

async function remove(id) {
  await visitorApi.remove(id)
  ElMessage.success('删除成功')
  load()
}

async function loadHikAppt() {
  if (!hikStatus.configured) return
  loadingHikAppt.value = true
  try {
    const res = await visitorApi.hikAppointments({
      visitorName: hikApptQuery.visitorName || undefined,
      phoneNo: hikApptQuery.phoneNo || undefined,
      pageNo: hikApptQuery.pageNo,
      pageSize: hikApptQuery.pageSize
    })
    hikApptList.value = res?.list || []
    hikApptTotal.value = res?.total || 0
  } finally {
    loadingHikAppt.value = false
  }
}

function searchHikAppt() {
  hikApptQuery.pageNo = 1
  loadHikAppt()
}

async function cancelHikAppt(orderId) {
  await visitorApi.cancelHikAppointment(orderId)
  ElMessage.success('已撤销海康访客预约')
  loadHikAppt()
}

async function loadHikVisit() {
  if (!hikStatus.configured) return
  loadingHikVisit.value = true
  try {
    const res = await visitorApi.hikVisiting({
      visitorName: hikVisitQuery.visitorName || undefined,
      phoneNo: hikVisitQuery.phoneNo || undefined,
      pageNo: hikVisitQuery.pageNo,
      pageSize: hikVisitQuery.pageSize
    })
    hikVisitList.value = res?.list || []
    hikVisitTotal.value = res?.total || 0
  } finally {
    loadingHikVisit.value = false
  }
}

function searchHikVisit() {
  hikVisitQuery.pageNo = 1
  loadHikVisit()
}

function openHikDialog() {
  const start = new Date(Date.now() + 5 * 60 * 1000)
  const end = new Date(start)
  end.setHours(23, 59, 0, 0)
  const defaultGroups = hikStatus.privilegeGroups
    .filter((g) => g.isDefault === 1)
    .slice(0, 1)
    .map((g) => g.privilegeGroupId)
  Object.assign(hikForm, {
    visitorName: '',
    phoneNo: '',
    gender: 1,
    receptionistId: '',
    receptionistName: '',
    privilegeGroupIds: defaultGroups,
    timeRange: [formatLocal(start), formatLocal(end)],
    plateNo: '',
    visitPurpose: '客户拜访',
    saveLocal: true
  })
  hikDialog.visible = true
  if (!receptionistOptions.value.length) {
    searchReceptionists('')
  }
}

async function submitHikAppointment() {
  if (!hikForm.visitorName.trim() || !hikForm.phoneNo.trim() || !hikForm.receptionistId) {
    ElMessage.warning('请填写访客姓名、手机号并选择海康受访人')
    return
  }
  const range = hikForm.timeRange || []
  submittingHik.value = true
  try {
    const res = await visitorApi.createHikAppointment({
      visitorName: hikForm.visitorName.trim(),
      phoneNo: hikForm.phoneNo.trim(),
      gender: hikForm.gender,
      receptionistId: hikForm.receptionistId,
      receptionistName: hikForm.receptionistName,
      privilegeGroupIds: hikForm.privilegeGroupIds,
      visitStartTime: range[0],
      visitEndTime: range[1],
      plateNo: hikForm.plateNo?.trim() || undefined,
      visitPurpose: hikForm.visitPurpose?.trim() || '客户拜访',
      saveLocal: hikForm.saveLocal
    })
    ElMessage.success('海康访客预约下发成功')
    hikDialog.visible = false
    if (res?.qrCode || res?.verificationCode) {
      showPassModal({
        visitorName: hikForm.visitorName,
        visitStartTime: res.visitStartTime,
        visitEndTime: res.visitEndTime,
        qrCode: res.qrCode,
        verificationCode: res.verificationCode
      })
    }
    load()
    if (activeTab.value === 'hikAppointments') loadHikAppt()
  } finally {
    submittingHik.value = false
  }
}

function showPassModal(row) {
  Object.assign(passDialog, {
    visible: true,
    visitorName: row.visitorName || '',
    visitStartTime: row.visitStartTime || '',
    visitEndTime: row.visitEndTime || '',
    verificationCode: row.verificationCode || '',
    qrCode: row.qrCode || ''
  })
}

async function copyQr() {
  try {
    await navigator.clipboard.writeText(passDialog.qrCode)
    ElMessage.success('已复制通行码内容')
  } catch {
    ElMessage.info('请手动全选复制上方通行码内容')
  }
}

function onTabChange(name) {
  if (name === 'local') load()
  if (name === 'hikAppointments') loadHikAppt()
  if (name === 'hikVisiting') loadHikVisit()
}

async function reloadActive() {
  await loadHikStatus()
  onTabChange(activeTab.value)
}

onMounted(async () => {
  await loadHikStatus()
  await load()
})
</script>

<style scoped>
.visitor-page {
  display: flex;
  flex-direction: column;
  gap: 10px;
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
.filter-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
.toolbar {
  margin-bottom: 12px;
}
.pass-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  font-size: 13px;
}
.pass-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.qr-label {
  font-size: 12px;
  color: var(--text-secondary, #64748b);
  margin-bottom: 6px;
}
</style>
