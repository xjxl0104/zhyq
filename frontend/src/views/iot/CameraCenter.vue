<template>
  <div class="page-container camera-center">
    <!-- 顶部状态条 -->
    <div class="camera-header">
      <div>
        <h3 class="page-title">智能安防 · 视频监控中心</h3>
        <div class="camera-subtitle">
          <el-tag :type="configStatus.configured ? 'success' : 'warning'" size="small" effect="plain">
            {{ configStatus.configured ? `已接入海康平台：${configStatus.apiUrl}` : '待配置海康 OpenAPI 凭据' }}
          </el-tag>
          <span class="subtitle-tip">按需取流（未点击不占带宽，关闭即停流；内置免插件解码，支持 1/4/9/16 分屏与 NVR 回放）</span>
        </div>
      </div>
      <div class="camera-header__actions">
        <el-button @click="openConfigDialog">接入配置</el-button>
        <el-button :loading="syncing" :disabled="!configStatus.configured" @click="syncToLedger">同步摄像头台账</el-button>
        <el-button type="primary" plain :loading="loadingCameras" @click="reloadAll(true)">刷新目录</el-button>
      </div>
    </div>

    <el-alert
      v-if="configLoaded && !configStatus.configured"
      title="尚未配置海康 iSecure Center OpenAPI 凭据"
      type="warning"
      show-icon
      :closable="false"
      style="margin-bottom: 14px"
    >
      <template #default>
        请点击右上角 <strong>「接入配置」</strong> 填写平台地址（如 <code>https://hik.dipark.tech</code>）、<code>AppKey</code> 与 <code>AppSecret</code>，保存后即自动拉取园区全部摄像头目录。
      </template>
    </el-alert>

    <el-tabs v-model="activeTab" class="camera-tabs">
      <!-- Tab 1: 实时监控墙 -->
      <el-tab-pane label="实时监控墙" name="live">
        <div class="live-layout">
          <!-- 左侧：区域树 + 摄像头列表 + 云台 -->
          <aside class="camera-sidebar">
            <div class="sidebar-block">
              <el-input
                v-model="searchKeyword"
                placeholder="搜索摄像头名称或编码"
                clearable
                @keyup.enter="loadCameras"
                @clear="loadCameras"
              >
                <template #append>
                  <el-button @click="loadCameras">查</el-button>
                </template>
              </el-input>
            </div>

            <div class="sidebar-block sidebar-tree" v-if="regionTree.length">
              <div class="sidebar-label">
                <span>监控区域</span>
                <el-button v-if="selectedRegion" link type="primary" size="small" @click="clearRegion">全部</el-button>
              </div>
              <el-tree
                :data="regionTree"
                :props="{ label: 'name', children: 'children' }"
                node-key="indexCode"
                highlight-current
                default-expand-all
                @node-click="onRegionClick"
              />
            </div>

            <div class="sidebar-block sidebar-cameras" v-loading="loadingCameras">
              <div class="sidebar-label">
                <span>监控点（{{ cameraList.length }}）</span>
                <span class="online-count">在线 {{ onlineCameraCount }}</span>
              </div>
              <div v-if="!cameraList.length" class="sidebar-empty">
                {{ configStatus.configured ? '当前区域暂无摄像头' : '请先点击右上角「接入配置」' }}
              </div>
              <ul v-else class="camera-list">
                <li
                  v-for="cam in cameraList"
                  :key="cam.cameraIndexCode"
                  class="camera-item"
                  :class="{ 'is-selected': activePane.cameraIndexCode === cam.cameraIndexCode }"
                  @click="playCamera(cam)"
                >
                  <span class="cam-dot" :class="cam.status === 1 ? 'is-online' : 'is-offline'"></span>
                  <div class="cam-info">
                    <div class="cam-name" :title="cam.cameraName">{{ cam.cameraName }}</div>
                    <div class="cam-meta">{{ formatRegionPath(cam.regionPathName) }}</div>
                  </div>
                  <el-button link type="primary" size="small" @click.stop="playCamera(cam)">预览</el-button>
                </li>
              </ul>
            </div>

            <!-- 云台控制（PTZ） -->
            <div class="sidebar-block ptz-panel">
              <div class="sidebar-label">
                <span>云台控制（PTZ）</span>
                <span class="ptz-target">{{ activePane.cameraName || '请先点播画面' }}</span>
              </div>
              <div class="ptz-grid">
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('LEFT_UP')" @mouseup="ptzStop('LEFT_UP')" @mouseleave="ptzStopIfHeld">↖</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('UP')" @mouseup="ptzStop('UP')" @mouseleave="ptzStopIfHeld">↑</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('RIGHT_UP')" @mouseup="ptzStop('RIGHT_UP')" @mouseleave="ptzStopIfHeld">↗</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('LEFT')" @mouseup="ptzStop('LEFT')" @mouseleave="ptzStopIfHeld">←</el-button>
                <el-button size="small" :disabled="!canPtz" @click="stopActivePane">停</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('RIGHT')" @mouseup="ptzStop('RIGHT')" @mouseleave="ptzStopIfHeld">→</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('LEFT_DOWN')" @mouseup="ptzStop('LEFT_DOWN')" @mouseleave="ptzStopIfHeld">↙</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('DOWN')" @mouseup="ptzStop('DOWN')" @mouseleave="ptzStopIfHeld">↓</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('RIGHT_DOWN')" @mouseup="ptzStop('RIGHT_DOWN')" @mouseleave="ptzStopIfHeld">↘</el-button>
              </div>
              <div class="ptz-zoom">
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('ZOOM_IN')" @mouseup="ptzStop('ZOOM_IN')" @mouseleave="ptzStopIfHeld">变倍 +</el-button>
                <el-button size="small" :disabled="!canPtz" @mousedown="ptzStart('ZOOM_OUT')" @mouseup="ptzStop('ZOOM_OUT')" @mouseleave="ptzStopIfHeld">变倍 -</el-button>
                <el-slider v-model="ptzSpeed" :min="1" :max="100" style="width: 90px; margin-left: 8px" />
              </div>
            </div>
          </aside>

          <!-- 右侧：工具栏 + 多宫格播放器 -->
          <main class="camera-stage">
            <div class="stage-toolbar">
              <div class="toolbar-group">
                <span class="toolbar-label">分屏：</span>
                <el-radio-group v-model="splitCount" size="small">
                  <el-radio-button :value="1">1 画面</el-radio-button>
                  <el-radio-button :value="4">4 画面</el-radio-button>
                  <el-radio-button :value="9">9 画面</el-radio-button>
                  <el-radio-button :value="16">16 画面</el-radio-button>
                </el-radio-group>
              </div>

              <div class="toolbar-group">
                <el-select v-model="protocol" size="small" style="width: 175px">
                  <el-option label="内置直通 (免插件推荐)" value="bridge" />
                  <el-option v-if="configStatus.relayEnabled" label="云端转发 (go2rtc)" value="relay" />
                  <el-option label="WSS 直连 (H5Player)" value="wss" />
                  <el-option label="HLSS 直连 (HTTPS HLS)" value="hlss" />
                  <el-option label="HLS (HTTP)" value="hls" />
                </el-select>
                <el-select v-if="protocol === 'bridge'" v-model="videoCodec" size="small" style="width: 130px">
                  <el-option label="H.264 (全浏览器)" value="h264" />
                  <el-option label="H.265 (原画)" value="h265" />
                </el-select>
                <el-select v-model="streamType" size="small" style="width: 120px">
                  <el-option label="子码流(流畅)" :value="1" />
                  <el-option label="主码流(高清)" :value="0" />
                </el-select>
              </div>

              <div class="toolbar-group">
                <el-button size="small" @click="liveGridRef?.captureActive()">抓图</el-button>
                <el-button size="small" @click="liveGridRef?.toggleFullscreen()">全屏</el-button>
                <el-button size="small" type="danger" plain @click="liveGridRef?.stopAll()">全部停止</el-button>
              </div>
            </div>

            <HikPlayerGrid
              ref="liveGridRef"
              :split-count="splitCount"
              :protocol="protocol"
              :h5-base-path="configStatus.h5PlayerBasePath || '/h5player'"
              @active-change="onActivePaneChange"
            />
          </main>
        </div>
      </el-tab-pane>

      <!-- Tab 2: 录像回放 -->
      <el-tab-pane label="录像回放" name="playback">
        <div class="playback-bar">
          <el-form :inline="true" :model="playbackForm">
            <el-form-item label="摄像头">
              <el-select
                v-model="playbackForm.cameraIndexCode"
                placeholder="请选择监控点"
                filterable
                style="width: 240px"
              >
                <el-option
                  v-for="c in cameraList"
                  :key="c.cameraIndexCode"
                  :label="c.cameraName"
                  :value="c.cameraIndexCode"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="时间范围">
              <el-date-picker
                v-model="playbackForm.timeRange"
                type="datetimerange"
                range-separator="至"
                start-placeholder="开始时间"
                end-placeholder="结束时间"
                style="width: 380px"
              />
            </el-form-item>
            <el-form-item label="存储位置">
              <el-select v-model="playbackForm.recordLocation" style="width: 140px">
                <el-option label="设备 NVR 存储" :value="1" />
                <el-option label="中心存储" :value="0" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="loadingPlayback" @click="startPlayback()">查询并回放</el-button>
              <el-button @click="playbackGridRef?.stopAll()">停止</el-button>
            </el-form-item>
          </el-form>
        </div>

        <div class="playback-body">
          <div class="playback-player">
            <HikPlayerGrid
              ref="playbackGridRef"
              :split-count="1"
              :protocol="protocol"
              :h5-base-path="configStatus.h5PlayerBasePath || '/h5player'"
            />
          </div>
          <div class="playback-segments" v-if="playbackSegments.length">
            <div class="sidebar-label">录像片段（{{ playbackSegments.length }}）</div>
            <el-table :data="playbackSegments" size="small" border max-height="460">
              <el-table-column prop="beginTime" label="开始时间" min-width="160" />
              <el-table-column prop="endTime" label="结束时间" min-width="160" />
              <el-table-column label="操作" width="80">
                <template #default="{ row }">
                  <el-button link type="primary" size="small" @click="playSegment(row)">播放</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </el-tab-pane>

      <!-- Tab 3: 本地设备台账 -->
      <el-tab-pane label="摄像头台账" name="ledger">
        <div class="search-bar">
          <el-form :inline="true" :model="ledgerQuery">
            <el-form-item label="设备编码">
              <el-input v-model="ledgerQuery.code" placeholder="cameraIndexCode" clearable style="width: 200px" />
            </el-form-item>
            <el-form-item label="状态">
              <el-select v-model="ledgerQuery.status" placeholder="全部" clearable style="width: 120px">
                <el-option v-for="(label, val) in statusMap" :key="val" :label="label" :value="Number(val)" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="loadLedger">查询</el-button>
              <el-button @click="resetLedger">重置</el-button>
              <el-button type="success" plain :loading="syncing" :disabled="!configStatus.configured" @click="syncToLedger">从海康平台同步</el-button>
            </el-form-item>
          </el-form>
        </div>

        <div class="table-card">
          <el-table :data="ledgerList" v-loading="loadingLedger" border stripe>
            <el-table-column type="index" label="序号" width="65" />
            <el-table-column prop="code" label="监控点编码" min-width="180" show-overflow-tooltip />
            <el-table-column prop="name" label="名称" min-width="160" />
            <el-table-column prop="vendor" label="厂商" width="110" />
            <el-table-column prop="location" label="区域/位置" min-width="180" show-overflow-tooltip />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
                  {{ statusMap[row.status] || '未知' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="160" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="previewFromLedger(row)">实时预览</el-button>
                <el-popconfirm title="确认从台账删除?" @confirm="removeLedger(row.id)">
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

    <!-- 海康 OpenAPI 接入配置弹窗 -->
    <el-dialog v-model="configDialog.visible" title="海康 iSecure Center 接入配置" width="520px">
      <el-form :model="configForm" label-width="96px">
        <el-form-item label="平台地址">
          <el-input v-model="configForm.apiUrl" placeholder="https://hik.dipark.tech" />
        </el-form-item>
        <el-form-item label="AppKey">
          <el-input v-model="configForm.appKey" placeholder="海康 OpenAPI AppKey" />
        </el-form-item>
        <el-form-item label="AppSecret">
          <el-input
            v-model="configForm.appSecret"
            type="password"
            show-password
            :placeholder="configStatus.hasSecret ? '留空保持已加密密钥不变' : '请输入 AppSecret'"
          />
        </el-form-item>
      </el-form>
      <div class="config-tip">
        保存后密钥将使用 AES-GCM 加密写入数据库，不会回传明文给浏览器；若海康平台 BIC 未绑定域名，后端会自动在严格证书校验下回退公网 IP Host 取流。
      </div>
      <template #footer>
        <el-button @click="configDialog.visible = false">取消</el-button>
        <el-button :loading="savingConfig" @click="submitConfig(false)">仅保存</el-button>
        <el-button type="primary" :loading="savingConfig" @click="submitConfig(true)">保存并测试连接</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { cameraApi, deviceApi } from '@/api/iot'
import HikPlayerGrid from './components/HikPlayerGrid.vue'

const statusMap = { 0: '未激活', 1: '在线', 2: '离线', 3: '故障', 4: '维护', 5: '停用' }

const activeTab = ref('live')
const configLoaded = ref(false)
const configStatus = reactive({
  configured: false,
  source: 'none',
  apiUrl: '',
  appKey: '',
  hasSecret: false,
  defaultProtocol: 'bridge',
  bridgeEnabled: true,
  relayEnabled: false,
  h5PlayerBasePath: '/h5player'
})

const configDialog = reactive({ visible: false })
const configForm = reactive({ apiUrl: 'https://hik.dipark.tech', appKey: '', appSecret: '' })
const savingConfig = ref(false)

const splitCount = ref(4)
const protocol = ref('bridge')
const videoCodec = ref('h264')
const streamType = ref(1)
const liveGridRef = ref(null)
const playbackGridRef = ref(null)

const regionTree = ref([])
const selectedRegion = ref('')
const searchKeyword = ref('')
const loadingCameras = ref(false)
const cameraList = ref([])
const syncing = ref(false)

const activePane = reactive({ index: 0, cameraIndexCode: '', cameraName: '', url: '' })
const ptzSpeed = ref(50)
let heldPtzCommand = ''

const canPtz = computed(() => Boolean(activePane.cameraIndexCode && configStatus.configured))
const onlineCameraCount = computed(() => cameraList.value.filter((c) => c.status === 1).length)

const now = new Date()
const twoHoursAgo = new Date(now.getTime() - 2 * 60 * 60 * 1000)
const playbackForm = reactive({
  cameraIndexCode: '',
  timeRange: [twoHoursAgo, now],
  recordLocation: 1
})
const loadingPlayback = ref(false)
const playbackSegments = ref([])

const loadingLedger = ref(false)
const ledgerList = ref([])
const ledgerTotal = ref(0)
const ledgerQuery = reactive({ pageNo: 1, pageSize: 20, code: '', status: null })

function formatRegionPath(raw) {
  if (!raw) return '未分配区域'
  return raw.replace(/@/g, ' / ').replace(/^\s*\/\s*|\s*\/\s*$/g, '')
}

function toHikIso8601(dateObj) {
  const d = dateObj instanceof Date ? dateObj : new Date(dateObj)
  const pad = (n, len = 2) => String(n).padStart(len, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}.000+08:00`
}

function openConfigDialog() {
  configForm.apiUrl = configStatus.apiUrl || 'https://hik.dipark.tech'
  configForm.appKey = configStatus.appKey || ''
  configForm.appSecret = ''
  configDialog.visible = true
}

async function submitConfig(testNow) {
  if (!configForm.apiUrl.trim() || !configForm.appKey.trim()) {
    ElMessage.warning('请填写海康平台地址和 AppKey')
    return
  }
  savingConfig.value = true
  try {
    const msg = await cameraApi.saveConfig({
      apiUrl: configForm.apiUrl.trim(),
      appKey: configForm.appKey.trim(),
      appSecret: configForm.appSecret.trim(),
      testNow
    })
    ElMessage.success(msg || '配置保存成功')
    configDialog.visible = false
    await reloadAll(true)
  } finally {
    savingConfig.value = false
  }
}

async function loadConfigStatus() {
  try {
    const res = await cameraApi.configStatus()
    Object.assign(configStatus, res || {})
    if (res?.defaultProtocol) {
      protocol.value = res.defaultProtocol
    }
  } finally {
    configLoaded.value = true
  }
}

async function loadRegions(refresh = false) {
  if (!configStatus.configured) return
  try {
    regionTree.value = (await cameraApi.regions(refresh)) || []
  } catch {
    regionTree.value = []
  }
}

async function loadCameras() {
  if (!configStatus.configured) {
    cameraList.value = []
    return
  }
  loadingCameras.value = true
  try {
    const res = await cameraApi.list({
      regionIndexCode: selectedRegion.value || undefined,
      keyword: searchKeyword.value || undefined,
      pageNo: 1,
      pageSize: 200
    })
    cameraList.value = res?.list || []
  } finally {
    loadingCameras.value = false
  }
}

async function reloadAll(refreshRegions = false) {
  await loadConfigStatus()
  if (configStatus.configured) {
    await Promise.all([loadRegions(refreshRegions), loadCameras()])
  }
  await loadLedger()
}

function onRegionClick(node) {
  selectedRegion.value = node?.indexCode || ''
  loadCameras()
}

function clearRegion() {
  selectedRegion.value = ''
  loadCameras()
}

function onActivePaneChange({ index, pane }) {
  Object.assign(activePane, { index, ...(pane || {}) })
}

async function playCamera(cam) {
  if (!configStatus.configured) {
    ElMessage.warning('请先点击右上角「接入配置」填写海康凭据')
    return
  }
  try {
    const res = await cameraApi.previewUrl({
      cameraIndexCode: cam.cameraIndexCode,
      streamType: streamType.value,
      protocol: protocol.value,
      videoCodec: videoCodec.value,
      transmode: 1
    })
    await liveGridRef.value?.playStream({
      cameraIndexCode: cam.cameraIndexCode,
      cameraName: cam.cameraName,
      url: res.url,
      protocol: res.protocol || protocol.value,
      streamType: streamType.value,
      mode: 'preview'
    })
  } catch (e) {
    console.warn('获取预览流失败:', e)
  }
}

function stopActivePane() {
  liveGridRef.value?.stopPane(activePane.index)
}

async function ptzStart(command) {
  if (!canPtz.value) return
  heldPtzCommand = command
  try {
    await cameraApi.ptz({
      cameraIndexCode: activePane.cameraIndexCode,
      command,
      action: 0,
      speed: ptzSpeed.value
    })
  } catch {
    heldPtzCommand = ''
  }
}

async function ptzStop(command) {
  if (!canPtz.value) return
  heldPtzCommand = ''
  try {
    await cameraApi.ptz({
      cameraIndexCode: activePane.cameraIndexCode,
      command,
      action: 1,
      speed: ptzSpeed.value
    })
  } catch { /* 忽略 */ }
}

function ptzStopIfHeld() {
  if (heldPtzCommand) {
    const cmd = heldPtzCommand
    heldPtzCommand = ''
    ptzStop(cmd)
  }
}

async function startPlayback(customRange) {
  if (!playbackForm.cameraIndexCode) {
    ElMessage.warning('请先选择需要回放的摄像头')
    return
  }
  const range = Array.isArray(customRange) ? customRange : playbackForm.timeRange
  if (!range || range.length !== 2) {
    ElMessage.warning('请选择回放时间范围')
    return
  }
  loadingPlayback.value = true
  try {
    const beginTime = typeof range[0] === 'string' ? range[0] : toHikIso8601(range[0])
    const endTime = typeof range[1] === 'string' ? range[1] : toHikIso8601(range[1])
    const res = await cameraApi.playbackUrl({
      cameraIndexCode: playbackForm.cameraIndexCode,
      beginTime,
      endTime,
      recordLocation: playbackForm.recordLocation,
      protocol: protocol.value,
      videoCodec: videoCodec.value,
      transmode: 1
    })
    playbackSegments.value = res?.segments || []
    const cam = cameraList.value.find((c) => c.cameraIndexCode === playbackForm.cameraIndexCode)
    await playbackGridRef.value?.playStream({
      cameraIndexCode: playbackForm.cameraIndexCode,
      cameraName: `${cam?.cameraName || playbackForm.cameraIndexCode} (回放)`,
      url: res.url,
      protocol: res.protocol || protocol.value,
      mode: 'playback',
      beginTime,
      endTime,
      targetIndex: 0
    })
  } finally {
    loadingPlayback.value = false
  }
}

function playSegment(seg) {
  startPlayback([seg.beginTime, seg.endTime])
}

async function syncToLedger() {
  syncing.value = true
  try {
    const res = await cameraApi.sync({})
    ElMessage.success(`同步完成：新增 ${res?.created || 0} 个，更新 ${res?.updated || 0} 个`)
    await loadLedger()
  } finally {
    syncing.value = false
  }
}

async function loadLedger() {
  loadingLedger.value = true
  try {
    const res = await deviceApi.page({ ...ledgerQuery, category: '摄像头' })
    ledgerList.value = res?.records || []
    ledgerTotal.value = res?.total || 0
  } finally {
    loadingLedger.value = false
  }
}

function resetLedger() {
  Object.assign(ledgerQuery, { pageNo: 1, code: '', status: null })
  loadLedger()
}

async function removeLedger(id) {
  await deviceApi.remove(id)
  ElMessage.success('已删除')
  loadLedger()
}

async function previewFromLedger(row) {
  activeTab.value = 'live'
  await playCamera({ cameraIndexCode: row.code, cameraName: row.name })
}

onMounted(() => {
  reloadAll(false)
})
</script>

<style scoped>
.camera-center {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.camera-header {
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
.camera-subtitle {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.subtitle-tip {
  color: var(--text-secondary, #64748b);
  font-size: 12px;
}
.camera-header__actions {
  display: flex;
  gap: 8px;
}
.config-tip {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-secondary, #64748b);
  line-height: 1.6;
}
.live-layout {
  display: grid;
  grid-template-columns: 290px minmax(0, 1fr);
  gap: 14px;
  align-items: stretch;
}
.camera-sidebar {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}
.sidebar-block {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 8px;
  padding: 10px;
}
.sidebar-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 8px;
}
.online-count,
.ptz-target {
  font-size: 12px;
  font-weight: 400;
  color: #16a34a;
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sidebar-tree {
  max-height: 210px;
  overflow: auto;
}
.sidebar-cameras {
  flex: 1;
  min-height: 220px;
  max-height: 360px;
  display: flex;
  flex-direction: column;
}
.sidebar-empty {
  color: #94a3b8;
  font-size: 12px;
  text-align: center;
  padding: 24px 8px;
}
.camera-list {
  list-style: none;
  margin: 0;
  padding: 0;
  overflow: auto;
  flex: 1;
}
.camera-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 6px;
  border-radius: 6px;
  cursor: pointer;
  border-bottom: 1px solid var(--el-border-color-extra-light, #f1f5f9);
}
.camera-item:hover {
  background: var(--el-fill-color-light, #f8fafc);
}
.camera-item.is-selected {
  background: #eff6ff;
}
.cam-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}
.cam-dot.is-online {
  background: #16a34a;
}
.cam-dot.is-offline {
  background: #94a3b8;
}
.cam-info {
  flex: 1;
  min-width: 0;
}
.cam-name {
  font-size: 13px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cam-meta {
  font-size: 11px;
  color: #94a3b8;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ptz-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
  margin-bottom: 8px;
}
.ptz-grid .el-button {
  margin: 0;
}
.ptz-zoom {
  display: flex;
  align-items: center;
  gap: 6px;
}
.camera-stage {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}
.stage-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 12px;
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 8px;
}
.toolbar-group {
  display: flex;
  align-items: center;
  gap: 8px;
}
.toolbar-label {
  font-size: 13px;
  color: var(--text-secondary, #64748b);
}
.playback-bar {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 8px;
  padding: 14px 14px 0;
  margin-bottom: 12px;
}
.playback-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 360px;
  gap: 14px;
}
.playback-segments {
  background: var(--el-bg-color, #fff);
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-radius: 8px;
  padding: 12px;
}
.pager {
  margin-top: 14px;
  justify-content: flex-end;
}
@media (max-width: 1100px) {
  .live-layout,
  .playback-body {
    grid-template-columns: 1fr;
  }
}
</style>
