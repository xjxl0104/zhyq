<template>
  <div class="tenant-portal-shell">
    <!-- 未登录视图 -->
    <div v-if="!loggedIn" class="login-wrap">
      <div class="login-card">
        <div class="login-brand">
          <div class="brand-badge">DI PARK</div>
          <h2>入驻企业 · 员工门禁自助申报</h2>
        </div>
        <el-form label-position="top" @submit.prevent="handleLogin()">
          <el-form-item label="企业门禁账号">
            <el-input v-model="loginForm.username" placeholder="请输入园区物业分配的企业账号" size="large" />
          </el-form-item>
          <el-form-item label="登录密码">
            <el-input
              v-model="loginForm.password"
              type="password"
              show-password
              placeholder="请输入登录密码"
              size="large"
              @keyup.enter="handleLogin()"
            />
          </el-form-item>
          <el-button type="primary" size="large" class="full-btn" :loading="loggingIn" @click="handleLogin()">
            登录企业门禁工作台
          </el-button>
        </el-form>
      </div>
    </div>

    <!-- 已登录视图 -->
    <div v-else class="portal-main">
      <div class="portal-topbar">
        <div class="portal-title-group">
          <div class="brand-chip">DI PARK 企业门禁自助端</div>
          <h2>{{ profile.tenantName }}</h2>
          <div class="org-badges">
            <el-tag type="primary" effect="plain" size="small">所属门禁组织：{{ profile.orgName }}</el-tag>
            <el-tag v-if="profile.inactivityRuleEnabled" type="warning" effect="plain" size="small">
              连续 {{ profile.inactiveDays }} 天未打卡自动失效
            </el-tag>
          </div>
        </div>
        <div class="topbar-actions">
          <el-button plain :loading="loadingData" @click="loadAll()">刷新</el-button>
          <el-button type="danger" plain @click="handleLogout()">退出登录</el-button>
        </div>
      </div>

      <!-- 本组织权限摘要卡 -->
      <div class="summary-grid">
        <div class="summary-card">
          <div class="summary-label">本组织默认门禁点</div>
          <div class="summary-value is-text">{{ profile.doorNames || '待园区配置' }}</div>
        </div>
        <div class="summary-card">
          <div class="summary-label">本组织默认电梯楼层</div>
          <div class="summary-value is-text">{{ profile.floorNames || '待园区配置' }}</div>
        </div>
        <div class="summary-card">
          <div class="summary-label">在权员工 / 未打卡失效 / 待审</div>
          <div class="summary-value">
            <span class="num-green">{{ profile.activeMemberCount }}</span>
            <span class="num-sep">/</span>
            <span class="num-warn">{{ profile.autoExpiredCount }}</span>
            <span class="num-sep">/</span>
            <span class="num-blue">{{ profile.pendingRequestCount }}</span>
          </div>
        </div>
      </div>

      <el-tabs v-model="activeTab" class="portal-tabs">
        <!-- Tab 1: 录入新员工 -->
        <el-tab-pane label="录入新员工" name="enroll">
          <div class="panel-card">
            <el-form label-width="105px" class="enroll-form">
              <el-form-item v-if="(profile.subOrgs || []).length > 1" label="楼层 / 子组织" required>
                <el-select
                  v-model="enrollForm.targetOrgRefId"
                  placeholder="请选择员工所属的楼层子组织"
                  style="width: 100%"
                  @change="onSubOrgChange"
                >
                  <el-option
                    v-for="o in profile.subOrgs"
                    :key="o.id"
                    :label="`${o.orgPathName || o.orgName}${o.floorNames ? `（${o.floorNames}）` : ''}`"
                    :value="o.id"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="员工姓名" required>
                <el-input v-model="enrollForm.personName" placeholder="请输入员工真实姓名" />
              </el-form-item>
              <el-form-item label="手机号">
                <el-input v-model="enrollForm.phoneNo" placeholder="用于联系及身份核对" />
              </el-form-item>
              <el-form-item label="员工类型" required>
                <el-radio-group v-model="enrollForm.workerType">
                  <el-radio value="REGULAR">正式员工</el-radio>
                  <el-radio value="TEMP">临时工</el-radio>
                </el-radio-group>
              </el-form-item>
              <el-form-item label="性别">
                <el-radio-group v-model="enrollForm.gender">
                  <el-radio value="1">男</el-radio>
                  <el-radio value="2">女</el-radio>
                </el-radio-group>
              </el-form-item>
              <el-form-item label="门禁卡号">
                <el-input v-model="enrollForm.cardNo" placeholder="选填，刷脸员工可不填" />
              </el-form-item>
              <el-form-item label="工号 / 备注">
                <el-input v-model="enrollForm.remark" placeholder="选填，如：仓库装卸临时工" />
              </el-form-item>
              <el-form-item label="人脸照片" required>
                <div class="face-box">
                  <input type="file" accept="image/*" capture="user" @change="onPickFace" />
                  <img v-if="enrollForm.facePreview" :src="enrollForm.facePreview" class="face-preview" alt="人脸预览" />
                </div>
              </el-form-item>
              <el-form-item>
                <el-button type="primary" size="large" :loading="submitting" @click="submitEnroll()">
                  提交至园区确认开通
                </el-button>
              </el-form-item>
            </el-form>
          </div>
        </el-tab-pane>

        <!-- Tab 2: 本企业员工状态 -->
        <el-tab-pane label="本企业员工状态" name="members">
          <div class="panel-card">
            <el-table :data="memberList" v-loading="loadingData" border stripe empty-text="本企业组织暂无已开通人员">
              <el-table-column prop="personName" label="姓名" min-width="100" />
              <el-table-column prop="orgName" label="所属组织 / 楼层" min-width="160" show-overflow-tooltip />
              <el-table-column prop="phoneNo" label="手机号" width="125" />
              <el-table-column label="类型" width="90" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.workerType === 'TEMP' ? 'warning' : 'info'" size="small">
                    {{ row.workerType === 'TEMP' ? '临时工' : '正式员工' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="门禁状态" width="145" align="center">
                <template #default="{ row }">
                  <el-tag :type="memberStatusType(row.status)" size="small">
                    {{ memberStatusLabel(row.status) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="最后打卡时间" width="165">
                <template #default="{ row }">{{ row.lastPassTime || '-' }}</template>
              </el-table-column>
              <el-table-column label="操作" width="140" fixed="right" align="center">
                <template #default="{ row }">
                  <el-button
                    v-if="row.status === 'AUTO_EXPIRED' || row.status === 'FROZEN'"
                    link
                    type="success"
                    size="small"
                    @click="submitMemberAction(row, 'RESTORE')"
                  >
                    申请恢复
                  </el-button>
                  <el-button
                    v-if="row.status === 'ACTIVE'"
                    link
                    type="warning"
                    size="small"
                    @click="submitMemberAction(row, 'FREEZE')"
                  >
                    离职停权
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>

        <!-- Tab 3: 申报审核进度 -->
        <el-tab-pane :label="`申报审核进度${profile.pendingRequestCount ? ` (${profile.pendingRequestCount})` : ''}`" name="requests">
          <div class="panel-card">
            <el-table :data="requestList" v-loading="loadingData" border stripe empty-text="暂无申报记录">
              <el-table-column prop="createTime" label="提交时间" width="165" />
              <el-table-column prop="personName" label="员工姓名" min-width="100" />
              <el-table-column prop="orgName" label="目标子组织" min-width="140" show-overflow-tooltip />
              <el-table-column label="申请类型" width="105" align="center">
                <template #default="{ row }">
                  <el-tag size="small" effect="plain">{{ requestTypeLabel(row.requestType) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="人员类型" width="90" align="center">
                <template #default="{ row }">
                  {{ row.workerType === 'TEMP' ? '临时工' : '正式员工' }}
                </template>
              </el-table-column>
              <el-table-column label="审核状态" width="110" align="center">
                <template #default="{ row }">
                  <el-tag :type="reqStatusType(row.status)" size="small">{{ reqStatusLabel(row.status) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="reviewRemark" label="园区审核意见" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">{{ row.reviewRemark || row.syncMessage || '-' }}</template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { tenantPortalApi } from '@/api/iot'

const loggedIn = ref(Boolean(localStorage.getItem(tenantPortalApi.TOKEN_KEY)))
const loggingIn = ref(false)
const loadingData = ref(false)
const submitting = ref(false)
const activeTab = ref('enroll')

const loginForm = reactive({ username: '', password: '' })
const profile = reactive({
  tenantName: '',
  orgRefId: null,
  orgName: '',
  orgPathName: '',
  doorNames: '',
  floorNames: '',
  defaultWorkerType: 'REGULAR',
  subOrgs: [],
  activeMemberCount: 0,
  autoExpiredCount: 0,
  pendingRequestCount: 0,
  inactivityRuleEnabled: true,
  inactiveDays: 7
})

const memberList = ref([])
const requestList = ref([])

const enrollForm = reactive({
  targetOrgRefId: null,
  personName: '',
  phoneNo: '',
  workerType: 'REGULAR',
  gender: '1',
  cardNo: '',
  remark: '',
  faceDataBase64: '',
  facePreview: ''
})

function onSubOrgChange(id) {
  const chosen = (profile.subOrgs || []).find((o) => o.id === id)
  if (chosen?.defaultWorkerType) {
    enrollForm.workerType = chosen.defaultWorkerType
  }
}

function memberStatusType(st) {
  if (st === 'ACTIVE') return 'success'
  if (st === 'AUTO_EXPIRED') return 'danger'
  if (st === 'FROZEN') return 'warning'
  return 'info'
}

function memberStatusLabel(st) {
  return {
    ACTIVE: '生效中',
    AUTO_EXPIRED: '未打卡自动失效',
    FROZEN: '已冻结',
    REVOKED: '已回收'
  }[st] || st
}

function requestTypeLabel(t) {
  return { ENROLL: '新人录入', RESTORE: '申请恢复', FREEZE: '离职停权' }[t] || t
}

function reqStatusType(st) {
  if (st === 'APPROVED') return 'success'
  if (st === 'REJECTED') return 'danger'
  return 'warning'
}

function reqStatusLabel(st) {
  return { PENDING: '待园区确认', APPROVED: '已通过', REJECTED: '已驳回' }[st] || st
}

async function handleLogin() {
  if (!loginForm.username.trim() || !loginForm.password) {
    ElMessage.warning('请输入账号和密码')
    return
  }
  loggingIn.value = true
  try {
    const res = await tenantPortalApi.login({
      username: loginForm.username.trim(),
      password: loginForm.password
    })
    localStorage.setItem(tenantPortalApi.TOKEN_KEY, res.token)
    loggedIn.value = true
    ElMessage.success(`欢迎登录，${res.tenantName}`)
    await loadAll()
  } finally {
    loggingIn.value = false
  }
}

function handleLogout() {
  localStorage.removeItem(tenantPortalApi.TOKEN_KEY)
  loggedIn.value = false
}

async function loadAll() {
  if (!loggedIn.value) return
  loadingData.value = true
  try {
    const [me, members, reqs] = await Promise.all([
      tenantPortalApi.me(),
      tenantPortalApi.members(),
      tenantPortalApi.requests()
    ])
    Object.assign(profile, me || {})
    if (!enrollForm.targetOrgRefId && (profile.subOrgs || []).length) {
      const firstLeaf = profile.subOrgs.find((o) => o.id !== profile.orgRefId && o.floorNames) || profile.subOrgs[0]
      enrollForm.targetOrgRefId = firstLeaf.id
    }
    enrollForm.workerType = profile.defaultWorkerType || 'REGULAR'
    memberList.value = Array.isArray(members) ? members : []
    requestList.value = Array.isArray(reqs) ? reqs : []
  } catch {
    if (!localStorage.getItem(tenantPortalApi.TOKEN_KEY)) {
      loggedIn.value = false
    }
  } finally {
    loadingData.value = false
  }
}

async function compressFace(file) {
  const dataUrl = await new Promise((resolve, reject) => {
    const r = new FileReader()
    r.onload = () => resolve(String(r.result || ''))
    r.onerror = () => reject(new Error('读取图片失败'))
    r.readAsDataURL(file)
  })
  const img = await new Promise((resolve, reject) => {
    const el = new Image()
    el.onload = () => resolve(el)
    el.onerror = () => reject(new Error('解析图片失败'))
    el.src = dataUrl
  })
  const maxDim = 640
  let { width, height } = img
  if (width > maxDim || height > maxDim) {
    const ratio = Math.min(maxDim / width, maxDim / height)
    width = Math.round(width * ratio)
    height = Math.round(height * ratio)
  }
  const canvas = document.createElement('canvas')
  canvas.width = width
  canvas.height = height
  canvas.getContext('2d').drawImage(img, 0, 0, width, height)
  let q = 0.85
  let out = canvas.toDataURL('image/jpeg', q)
  while (out.length > 240000 && q > 0.4) {
    q -= 0.1
    out = canvas.toDataURL('image/jpeg', q)
  }
  return out
}

async function onPickFace(e) {
  const file = e?.target?.files?.[0]
  if (!file) return
  try {
    const b64 = await compressFace(file)
    enrollForm.faceDataBase64 = b64
    enrollForm.facePreview = b64
  } catch (err) {
    ElMessage.error(err?.message || '照片处理失败')
  }
}

async function submitEnroll() {
  if (!enrollForm.personName.trim()) {
    ElMessage.warning('请输入员工姓名')
    return
  }
  if (!enrollForm.faceDataBase64 && !enrollForm.cardNo.trim()) {
    ElMessage.warning('请上传人脸照片或填写门禁卡号')
    return
  }
  submitting.value = true
  try {
    const res = await tenantPortalApi.submitRequest({
      requestType: 'ENROLL',
      targetOrgRefId: enrollForm.targetOrgRefId || undefined,
      personName: enrollForm.personName.trim(),
      phoneNo: enrollForm.phoneNo.trim(),
      workerType: enrollForm.workerType,
      gender: enrollForm.gender,
      cardNo: enrollForm.cardNo.trim(),
      remark: enrollForm.remark.trim(),
      faceDataBase64: enrollForm.faceDataBase64 || null
    })
    ElMessage.success(res?.message || '已提交园区后台确认')
    Object.assign(enrollForm, {
      personName: '',
      phoneNo: '',
      cardNo: '',
      remark: '',
      faceDataBase64: '',
      facePreview: ''
    })
    activeTab.value = 'requests'
    await loadAll()
  } finally {
    submitting.value = false
  }
}

async function submitMemberAction(row, type) {
  const label = type === 'RESTORE' ? '申请恢复通行权限' : '申请离职停权'
  try {
    await ElMessageBox.confirm(`确认为员工「${row.personName}」提交【${label}】至园区后台确认？`, label, {
      confirmButtonText: '确认提交',
      cancelButtonText: '取消',
      type: type === 'RESTORE' ? 'info' : 'warning'
    })
  } catch {
    return
  }
  const res = await tenantPortalApi.submitRequest({
    requestType: type,
    personId: row.personId,
    personName: row.personName,
    remark: label
  })
  ElMessage.success(res?.message || '已提交至园区后台确认')
  activeTab.value = 'requests'
  await loadAll()
}

onMounted(() => {
  if (loggedIn.value) loadAll()
})
</script>

<style scoped>
.tenant-portal-shell {
  min-height: 100vh;
  background: #f1f5f9;
  padding: 20px;
  box-sizing: border-box;
}
.login-wrap {
  min-height: calc(100vh - 40px);
  display: flex;
  align-items: center;
  justify-content: center;
}
.login-card {
  width: 100%;
  max-width: 400px;
  background: #fff;
  border-radius: 14px;
  padding: 32px 28px;
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.08);
}
.login-brand {
  text-align: center;
  margin-bottom: 24px;
}
.brand-badge {
  display: inline-block;
  background: #1d4ed8;
  color: #fff;
  font-weight: 700;
  font-size: 12px;
  letter-spacing: 1px;
  padding: 4px 12px;
  border-radius: 999px;
  margin-bottom: 10px;
}
.login-brand h2 {
  margin: 0;
  font-size: 20px;
  color: #0f172a;
}
.full-btn {
  width: 100%;
  margin-top: 6px;
}
.portal-main {
  max-width: 1040px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.portal-topbar {
  background: #fff;
  border-radius: 12px;
  padding: 16px 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  border: 1px solid #e2e8f0;
}
.brand-chip {
  font-size: 12px;
  font-weight: 600;
  color: #2563eb;
  margin-bottom: 4px;
}
.portal-title-group h2 {
  margin: 0 0 8px;
  font-size: 20px;
  color: #0f172a;
}
.org-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.topbar-actions {
  display: flex;
  gap: 8px;
}
.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.summary-card {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 14px 16px;
}
.summary-label {
  font-size: 12px;
  color: #64748b;
  margin-bottom: 6px;
}
.summary-value {
  font-size: 20px;
  font-weight: 700;
  color: #0f172a;
}
.summary-value.is-text {
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
}
.num-green { color: #16a34a; }
.num-warn { color: #ea580c; }
.num-blue { color: #2563eb; }
.num-sep { color: #cbd5e1; margin: 0 6px; font-weight: 400; }
.panel-card {
  background: #fff;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 18px;
}
.enroll-form {
  max-width: 560px;
}
.face-box {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.face-preview {
  width: 140px;
  height: 140px;
  object-fit: cover;
  border-radius: 10px;
  border: 1px solid #cbd5e1;
}

@media (max-width: 768px) {
  .tenant-portal-shell { padding: 12px; }
  .summary-grid { grid-template-columns: 1fr; }
}
</style>
