<template>
  <div class="inv-shell">
    <div class="inv-wrap">
      <header class="inv-hero">
        <div class="inv-hero-tag">DIPARK 智慧园区 · 电子发票直传</div>
        <h1 class="inv-hero-title">上传电子发票至缴费单</h1>
        <p class="inv-hero-sub">免登录安全直传 · 自动标准命名归档并标记已开票</p>
      </header>

      <div v-if="loading" class="inv-card inv-state">
        <div class="inv-spinner" />
        <div class="inv-state-title">正在读取账单信息…</div>
      </div>

      <div v-else-if="loadError" class="inv-card inv-state inv-state-err">
        <div class="inv-badge-icon err">!</div>
        <div class="inv-state-title">链接暂不可用</div>
        <p class="inv-state-desc">{{ loadError }}</p>
      </div>

      <template v-else-if="bill">
        <!-- 账单核心信息 -->
        <section class="inv-card bill-card">
          <div class="bill-head">
            <div class="bill-tags">
              <span class="tag-period">{{ bill.period || '当期' }}</span>
              <span class="tag-cat">{{ bill.category }}</span>
            </div>
            <span class="tag-status" :class="bill.invoiceStatus === 1 ? 'done' : 'pending'">
              {{ bill.invoiceStatus === 1 ? '✅ 已开票' : '⏳ 待开票' }}
            </span>
          </div>

          <div class="bill-tenant">{{ bill.tenantName || '未命名租户' }}</div>
          <div v-if="bill.unitName || bill.noticeNo" class="bill-sub">
            <span v-if="bill.unitName">单元/厂房：{{ bill.unitName }}</span>
            <span v-if="bill.unitName && bill.noticeNo"> · </span>
            <span v-if="bill.noticeNo">单号：{{ bill.noticeNo }}</span>
          </div>

          <div class="bill-amounts">
            <div class="amt-box">
              <div class="amt-label">应收金额</div>
              <div class="amt-val">¥{{ fmtMoney(bill.totalDue) }}</div>
            </div>
            <div class="amt-box highlight">
              <div class="amt-label">回执实收</div>
              <div class="amt-val">¥{{ fmtMoney(bill.receivedAmount ?? bill.totalDue) }}</div>
            </div>
          </div>

          <!-- 合同开票信息折叠区 -->
          <div v-if="hasInvoiceProfile" class="profile-box">
            <button type="button" class="profile-toggle" @click="showProfile = !showProfile">
              <span>📋 合同开票信息（{{ bill.invoiceTaxpayerType || bill.invoiceType || '点此核对' }}）</span>
              <span>{{ showProfile ? '收起 ▲' : '展开 ▼' }}</span>
            </button>
            <div v-if="showProfile" class="profile-grid">
              <div v-if="bill.invoiceTitle" class="pf-row">
                <span class="pf-k">开票抬头</span>
                <span class="pf-v">{{ bill.invoiceTitle }}</span>
                <button type="button" class="copy-btn" @click="copyText(bill.invoiceTitle, '开票抬头')">复制</button>
              </div>
              <div v-if="bill.invoiceTaxNo" class="pf-row">
                <span class="pf-k">纳税人识别号</span>
                <span class="pf-v mono">{{ bill.invoiceTaxNo }}</span>
                <button type="button" class="copy-btn" @click="copyText(bill.invoiceTaxNo, '税号')">复制</button>
              </div>
              <div v-if="bill.invoiceTaxpayerType" class="pf-row">
                <span class="pf-k">纳税人类型</span>
                <span class="pf-v">{{ bill.invoiceTaxpayerType }}</span>
              </div>
              <div v-if="bill.invoiceType" class="pf-row">
                <span class="pf-k">发票类型</span>
                <span class="pf-v">{{ bill.invoiceType }}</span>
              </div>
              <div v-if="bill.invoiceBankName || bill.invoiceBankAccount" class="pf-row">
                <span class="pf-k">开户行及账号</span>
                <span class="pf-v">{{ [bill.invoiceBankName, bill.invoiceBankAccount].filter(Boolean).join(' ') }}</span>
                <button v-if="bill.invoiceBankAccount" type="button" class="copy-btn" @click="copyText(bill.invoiceBankAccount, '银行账号')">复制</button>
              </div>
              <div v-if="bill.invoiceEmail" class="pf-row">
                <span class="pf-k">收票邮箱/手机</span>
                <span class="pf-v">{{ bill.invoiceEmail }}</span>
                <button type="button" class="copy-btn" @click="copyText(bill.invoiceEmail, '收票邮箱')">复制</button>
              </div>
            </div>
          </div>
        </section>

        <!-- 上传成功反馈 -->
        <section v-if="successMsg" class="inv-card ok-banner">
          <div class="ok-head">✅ 上传成功并已自动归档</div>
          <p class="ok-desc">{{ successMsg }}</p>
          <p v-if="lastUploadedName" class="ok-file">归档文件名：{{ lastUploadedName }}</p>
        </section>

        <!-- 防错单软确认提醒 -->
        <section v-if="confirmState" class="inv-card warn-banner">
          <div class="warn-head">⚠️ 请核对是否选错发票文件</div>
          <p class="warn-desc">{{ confirmState.warning }}</p>
          <div class="warn-meta">
            <div v-if="confirmState.extractedBuyer">识别购买方：<b>{{ confirmState.extractedBuyer }}</b></div>
            <div v-if="confirmState.extractedAmount != null">识别金额：<b>¥{{ fmtMoney(confirmState.extractedAmount) }}</b></div>
            <div v-if="confirmState.extractedInvoiceNo">发票号码：<b>{{ confirmState.extractedInvoiceNo }}</b></div>
          </div>
          <div class="warn-actions">
            <button type="button" class="btn-ghost" :disabled="uploading" @click="resetSelection">重选文件</button>
            <button type="button" class="btn-warn" :disabled="uploading" @click="doUpload(true)">
              {{ uploading ? '上传中…' : '确认无误，强制上传到此账单' }}
            </button>
          </div>
        </section>

        <!-- 上传操作卡 -->
        <section class="inv-card upload-card">
          <div class="card-title">选择发票文件</div>
          <div class="card-tip">支持电子发票 PDF、OFD 原件或清晰拍照图片（单张不超过 30MB）</div>

          <label
            class="drop-zone"
            :class="{ 'has-file': !!selectedFile, 'is-drag': dragging }"
            @dragover.prevent="dragging = true"
            @dragleave.prevent="dragging = false"
            @drop.prevent="onDrop"
          >
            <input
              ref="fileInputRef"
              type="file"
              class="hidden-input"
              accept=".pdf,.ofd,image/*"
              @change="onFileChange"
            />
            <div class="dz-icon">{{ selectedFile ? '📄' : '📤' }}</div>
            <div v-if="selectedFile" class="dz-file">
              <div class="dz-name">{{ selectedFile.name }}</div>
              <div class="dz-size">{{ fmtSize(selectedFile.size) }} · 点击可重新选择</div>
            </div>
            <div v-else class="dz-empty">
              <div class="dz-main">点击此处选择发票文件</div>
              <div class="dz-sub">或将 PDF / OFD / 图片拖放到此处</div>
            </div>
          </label>

          <div class="uploader-row">
            <span class="up-lb">上传人（选填）</span>
            <input
              v-model.trim="uploaderName"
              type="text"
              maxlength="30"
              placeholder="例如：财务小张（方便群内回执记录）"
              class="up-input"
            />
          </div>

          <div v-if="uploadError" class="err-inline">{{ uploadError }}</div>

          <button
            type="button"
            class="btn-primary"
            :disabled="!selectedFile || uploading"
            @click="doUpload(false)"
          >
            {{ uploading ? '正在识别核对并归档…' : (bill.invoiceStatus === 1 ? '📤 补充上传发票到此账单' : '📤 确认上传并标记为已开票') }}
          </button>
        </section>

        <!-- 已上传发票清单 -->
        <section v-if="bill.existingInvoices && bill.existingInvoices.length" class="inv-card list-card">
          <div class="card-title">本账单已归档发票（{{ bill.existingInvoices.length }} 份）</div>
          <ul class="file-list">
            <li v-for="item in bill.existingInvoices" :key="item.id" class="file-item">
              <span class="fi-icon">🧾</span>
              <div class="fi-body">
                <div class="fi-name">{{ item.originalName }}</div>
                <div class="fi-meta">
                  <span v-if="item.fileSize">{{ fmtSize(item.fileSize) }}</span>
                  <span v-if="item.createTime"> · {{ formatTime(item.createTime) }}</span>
                </div>
              </div>
              <span class="fi-ok">已归档</span>
            </li>
          </ul>
        </section>

        <footer class="inv-footer">
          <span>安全提示：本链接仅绑定当前单张缴费通知单</span>
          <span v-if="bill.expiresAt"> · 有效期至 {{ formatDate(bill.expiresAt) }}</span>
        </footer>
      </template>

      <div v-if="toastText" class="toast-pill">{{ toastText }}</div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import axios from 'axios'

const route = useRoute()
const token = computed(() => String(route.params.token || '').trim())

const loading = ref(true)
const loadError = ref('')
const bill = ref(null)
const showProfile = ref(false)

const fileInputRef = ref(null)
const selectedFile = ref(null)
const dragging = ref(false)
const uploaderName = ref(localStorage.getItem('zhyq_public_inv_uploader') || '')

const uploading = ref(false)
const uploadError = ref('')
const confirmState = ref(null)
const successMsg = ref('')
const lastUploadedName = ref('')
const toastText = ref('')

const hasInvoiceProfile = computed(() => {
  const b = bill.value
  if (!b) return false
  return Boolean(
    b.invoiceTitle || b.invoiceTaxNo || b.invoiceTaxpayerType ||
    b.invoiceType || b.invoiceBankName || b.invoiceBankAccount || b.invoiceEmail
  )
})

async function loadBill() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await axios.get(`/api/open/invoice-upload/${encodeURIComponent(token.value)}`)
    const payload = res.data
    if (!payload || payload.code !== 0) {
      loadError.value = payload?.message || '无法加载账单信息，请从钉钉通知卡片重新打开'
      return
    }
    bill.value = payload.data
  } catch (e) {
    loadError.value = e?.response?.data?.message || '链接已失效或网络异常，请从钉钉通知卡片重新打开'
  } finally {
    loading.value = false
  }
}

function onFileChange(ev) {
  const f = ev?.target?.files?.[0]
  if (f) pickFile(f)
}

function onDrop(ev) {
  dragging.value = false
  const f = ev?.dataTransfer?.files?.[0]
  if (f) pickFile(f)
}

function pickFile(f) {
  uploadError.value = ''
  confirmState.value = null
  if (f.size > 30 * 1024 * 1024) {
    uploadError.value = '单个发票文件不能超过 30MB，请压缩后重试'
    return
  }
  selectedFile.value = f
}

function resetSelection() {
  selectedFile.value = null
  confirmState.value = null
  uploadError.value = ''
  if (fileInputRef.value) fileInputRef.value.value = ''
}

async function doUpload(force) {
  if (!selectedFile.value || uploading.value) return
  uploading.value = true
  uploadError.value = ''
  successMsg.value = ''
  try {
    if (uploaderName.value) {
      try { localStorage.setItem('zhyq_public_inv_uploader', uploaderName.value) } catch {}
    }
    const fd = new FormData()
    fd.append('file', selectedFile.value)
    fd.append('force', force ? 'true' : 'false')
    if (uploaderName.value) fd.append('uploaderName', uploaderName.value)

    const res = await axios.post(`/api/open/invoice-upload/${encodeURIComponent(token.value)}`, fd, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 60000
    })
    const payload = res.data
    if (!payload || payload.code !== 0) {
      uploadError.value = payload?.message || '上传失败，请稍后重试'
      return
    }
    const data = payload.data || {}
    if (data.status === 'NEED_CONFIRM') {
      confirmState.value = data
      return
    }
    confirmState.value = null
    successMsg.value = data.message || '发票已成功归档并标记为已开票'
    lastUploadedName.value = data.fileName || ''
    if (bill.value) {
      bill.value.invoiceStatus = 1
      if (Array.isArray(data.existingInvoices)) {
        bill.value.existingInvoices = data.existingInvoices
      }
    }
    selectedFile.value = null
    if (fileInputRef.value) fileInputRef.value.value = ''
  } catch (e) {
    uploadError.value = e?.response?.data?.message || '网络异常，上传失败，请重试'
  } finally {
    uploading.value = false
  }
}

async function copyText(val, label) {
  if (!val) return
  try {
    await navigator.clipboard.writeText(val)
    showToast(`已复制${label}`)
  } catch {
    const ta = document.createElement('textarea')
    ta.value = val
    document.body.appendChild(ta)
    ta.select()
    document.execCommand('copy')
    document.body.removeChild(ta)
    showToast(`已复制${label}`)
  }
}

function showToast(msg) {
  toastText.value = msg
  setTimeout(() => {
    if (toastText.value === msg) toastText.value = ''
  }, 1800)
}

function fmtMoney(v) {
  const n = Number(v)
  if (!Number.isFinite(n)) return '0.00'
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function fmtSize(bytes) {
  const n = Number(bytes) || 0
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / (1024 * 1024)).toFixed(2)} MB`
}

function formatTime(v) {
  if (!v) return ''
  return String(v).replace('T', ' ').slice(0, 16)
}

function formatDate(v) {
  if (!v) return ''
  return String(v).replace('T', ' ').slice(0, 10)
}

onMounted(loadBill)
</script>

<style scoped>
.inv-shell {
  min-height: 100vh;
  background: linear-gradient(160deg, #eef2ff 0%, #f8fafc 45%, #f0fdfa 100%);
  padding: 16px 14px 36px;
  font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif;
  color: #0f172a;
}

.inv-wrap {
  max-width: 540px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.inv-hero {
  background: linear-gradient(135deg, #2563eb 0%, #4f46e5 55%, #0d9488 100%);
  color: #fff;
  border-radius: 18px;
  padding: 20px 20px 18px;
  box-shadow: 0 12px 30px rgba(37, 99, 235, 0.22);
}
.inv-hero-tag {
  display: inline-block;
  font-size: 11px;
  letter-spacing: 0.4px;
  background: rgba(255, 255, 255, 0.18);
  padding: 3px 10px;
  border-radius: 999px;
  margin-bottom: 8px;
}
.inv-hero-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  line-height: 1.3;
}
.inv-hero-sub {
  margin: 6px 0 0;
  font-size: 12.5px;
  opacity: 0.9;
}

.inv-card {
  background: #fff;
  border-radius: 16px;
  padding: 16px 18px;
  box-shadow: 0 4px 18px rgba(15, 23, 42, 0.06);
  border: 1px solid rgba(148, 163, 184, 0.18);
}

.inv-state {
  text-align: center;
  padding: 36px 20px;
}
.inv-state-title {
  font-size: 16px;
  font-weight: 600;
  margin-top: 10px;
}
.inv-state-desc {
  font-size: 13px;
  color: #64748b;
  margin: 8px 0 0;
  line-height: 1.6;
}
.inv-badge-icon {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  margin: 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 22px;
  font-weight: 700;
}
.inv-badge-icon.err {
  background: #fef2f2;
  color: #dc2626;
}
.inv-spinner {
  width: 32px;
  height: 32px;
  border: 3px solid #e2e8f0;
  border-top-color: #2563eb;
  border-radius: 50%;
  margin: 0 auto;
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to { transform: rotate(360deg); }
}

.bill-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}
.bill-tags {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.tag-period {
  background: #eff6ff;
  color: #1d4ed8;
  font-weight: 700;
  font-size: 13px;
  padding: 3px 10px;
  border-radius: 8px;
}
.tag-cat {
  background: #f1f5f9;
  color: #334155;
  font-size: 12px;
  font-weight: 600;
  padding: 3px 9px;
  border-radius: 8px;
}
.tag-status {
  font-size: 12px;
  font-weight: 600;
  padding: 3px 10px;
  border-radius: 999px;
  white-space: nowrap;
}
.tag-status.done {
  background: #ecfdf5;
  color: #059669;
}
.tag-status.pending {
  background: #fffbeb;
  color: #d97706;
}

.bill-tenant {
  font-size: 18px;
  font-weight: 700;
  color: #0f172a;
  line-height: 1.35;
}
.bill-sub {
  font-size: 12.5px;
  color: #64748b;
  margin-top: 4px;
}

.bill-amounts {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  margin-top: 14px;
}
.amt-box {
  background: #f8fafc;
  border-radius: 12px;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
}
.amt-box.highlight {
  background: #eff6ff;
  border-color: #bfdbfe;
}
.amt-label {
  font-size: 11.5px;
  color: #64748b;
}
.amt-val {
  font-size: 18px;
  font-weight: 700;
  color: #0f172a;
  margin-top: 3px;
}
.amt-box.highlight .amt-val {
  color: #1d4ed8;
}

.profile-box {
  margin-top: 14px;
  border-top: 1px dashed #e2e8f0;
  padding-top: 12px;
}
.profile-toggle {
  width: 100%;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 9px 12px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  font-weight: 600;
  color: #334155;
  cursor: pointer;
}
.profile-grid {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.pf-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  line-height: 1.45;
}
.pf-k {
  color: #64748b;
  min-width: 82px;
  flex-shrink: 0;
}
.pf-v {
  color: #0f172a;
  font-weight: 500;
  flex: 1;
  word-break: break-all;
}
.pf-v.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.copy-btn {
  background: #eff6ff;
  color: #2563eb;
  border: 1px solid #bfdbfe;
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 11.5px;
  cursor: pointer;
  flex-shrink: 0;
}

.ok-banner {
  background: #ecfdf5;
  border-color: #a7f3d0;
}
.ok-head {
  font-size: 15px;
  font-weight: 700;
  color: #047857;
}
.ok-desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: #065f46;
  line-height: 1.55;
}
.ok-file {
  margin: 6px 0 0;
  font-size: 12px;
  color: #047857;
  word-break: break-all;
}

.warn-banner {
  background: #fffbeb;
  border-color: #fcd34d;
}
.warn-head {
  font-size: 15px;
  font-weight: 700;
  color: #b45309;
}
.warn-desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: #92400e;
  line-height: 1.55;
}
.warn-meta {
  margin-top: 8px;
  padding: 8px 10px;
  background: rgba(255, 255, 255, 0.7);
  border-radius: 8px;
  font-size: 12.5px;
  color: #78350f;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.warn-actions {
  display: flex;
  gap: 10px;
  margin-top: 12px;
}
.btn-ghost {
  flex: 1;
  background: #fff;
  color: #475569;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  padding: 10px;
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
}
.btn-warn {
  flex: 1.6;
  background: #d97706;
  color: #fff;
  border: none;
  border-radius: 10px;
  padding: 10px;
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
}

.card-title {
  font-size: 15px;
  font-weight: 700;
  color: #0f172a;
}
.card-tip {
  font-size: 12px;
  color: #64748b;
  margin-top: 4px;
}

.drop-zone {
  margin-top: 12px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  border: 2px dashed #93c5fd;
  background: #f8fafc;
  border-radius: 14px;
  padding: 26px 16px;
  cursor: pointer;
  transition: all 0.18s ease;
}
.drop-zone.is-drag,
.drop-zone:hover {
  border-color: #2563eb;
  background: #eff6ff;
}
.drop-zone.has-file {
  border-color: #10b981;
  background: #ecfdf5;
}
.hidden-input {
  display: none;
}
.dz-icon {
  font-size: 32px;
  line-height: 1;
}
.dz-main {
  margin-top: 10px;
  font-size: 15px;
  font-weight: 600;
  color: #1e40af;
}
.dz-sub {
  margin-top: 4px;
  font-size: 12px;
  color: #64748b;
}
.dz-name {
  margin-top: 10px;
  font-size: 14px;
  font-weight: 600;
  color: #065f46;
  word-break: break-all;
}
.dz-size {
  margin-top: 4px;
  font-size: 12px;
  color: #047857;
}

.uploader-row {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 10px;
}
.up-lb {
  font-size: 12.5px;
  color: #475569;
  white-space: nowrap;
}
.up-input {
  flex: 1;
  height: 38px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  padding: 0 12px;
  font-size: 13.5px;
  outline: none;
}
.up-input:focus {
  border-color: #2563eb;
}

.err-inline {
  margin-top: 10px;
  padding: 9px 12px;
  background: #fef2f2;
  color: #b91c1c;
  border: 1px solid #fecaca;
  border-radius: 10px;
  font-size: 13px;
}

.btn-primary {
  margin-top: 14px;
  width: 100%;
  height: 46px;
  border: none;
  border-radius: 12px;
  background: linear-gradient(135deg, #2563eb 0%, #4f46e5 100%);
  color: #fff;
  font-size: 15px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 0 8px 18px rgba(37, 99, 235, 0.25);
}
.btn-primary:disabled {
  opacity: 0.5;
  cursor: not-allowed;
  box-shadow: none;
}

.file-list {
  list-style: none;
  padding: 0;
  margin: 12px 0 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.file-item {
  display: flex;
  align-items: center;
  gap: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 10px 12px;
}
.fi-icon {
  font-size: 20px;
}
.fi-body {
  flex: 1;
  min-width: 0;
}
.fi-name {
  font-size: 13px;
  font-weight: 600;
  color: #0f172a;
  word-break: break-all;
}
.fi-meta {
  font-size: 11.5px;
  color: #64748b;
  margin-top: 2px;
}
.fi-ok {
  font-size: 11.5px;
  color: #059669;
  background: #ecfdf5;
  padding: 2px 8px;
  border-radius: 999px;
  font-weight: 600;
  white-space: nowrap;
}

.inv-footer {
  text-align: center;
  font-size: 11.5px;
  color: #94a3b8;
  padding: 4px 8px;
}

.toast-pill {
  position: fixed;
  left: 50%;
  bottom: 28px;
  transform: translateX(-50%);
  background: rgba(15, 23, 42, 0.88);
  color: #fff;
  padding: 8px 18px;
  border-radius: 999px;
  font-size: 13px;
  z-index: 99;
}
</style>
