<template>
  <div ref="stageRef" class="hik-stage" :class="{ 'is-fullscreen': isFullscreen }">
    <!-- 海康官方 H5Player 容器（WSS / WS 模式且 SDK 就绪时使用） -->
    <div
      v-show="useH5Engine && h5Ready"
      :id="containerId"
      class="hik-h5-canvas"
    ></div>

    <!-- 兜底/HLS 模式：多宫格网格（也用于 H5Player 未安装时的状态展示与快速切换） -->
    <div
      v-show="!useH5Engine || !h5Ready"
      class="hik-grid"
      :style="{ gridTemplateColumns: `repeat(${gridCols}, minmax(0, 1fr))` }"
    >
      <div
        v-for="(pane, idx) in visiblePanes"
        :key="idx"
        class="hik-pane"
        :class="{ 'is-active': activeIndex === idx }"
        @click="selectPane(idx)"
      >
        <div class="hik-pane__bar">
          <span class="hik-pane__title">
            <span class="hik-dot" :class="pane.url ? 'is-live' : ''"></span>
            {{ pane.cameraName || `窗口 ${idx + 1}` }}
          </span>
          <div class="hik-pane__actions" v-if="pane.url">
            <span class="hik-badge">{{ pane.mode === 'playback' ? '回放' : (pane.streamType === 0 ? '高清' : '流畅') }}</span>
            <button type="button" class="hik-mini-btn" title="停止该路" @click.stop="stopPane(idx)">×</button>
          </div>
        </div>

        <div class="hik-pane__body">
          <video
            v-if="pane.url && !useH5Engine"
            :ref="(el) => setVideoRef(idx, el)"
            class="hik-video"
            autoplay
            muted
            playsinline
            controls
          ></video>

          <div v-else-if="pane.loading" class="hik-empty">
            正在向海康平台申请按需流地址…
          </div>

          <div v-else-if="pane.error" class="hik-empty is-error">
            <div>{{ pane.error }}</div>
            <div v-if="pane.url" class="hik-url-box">{{ pane.url }}</div>
          </div>

          <div v-else-if="useH5Engine && !h5Ready && pane.url" class="hik-empty is-warn">
            <div class="hik-empty__title">已拿到海康 WSS 流地址，等待加载 H5Player 解码库</div>
            <div class="hik-empty__hint">
              请将海康官方 H5Player 资源放入 <code>frontend/public{{ h5BasePath }}/</code>，
              或点击右上角切换 <strong>HLS</strong> 协议直接播流。
            </div>
            <div class="hik-url-box">{{ pane.url }}</div>
          </div>

          <div v-else class="hik-empty">
            <span>点击左侧监控点即可按需取流（未点击不占带宽）</span>
          </div>
        </div>
      </div>
    </div>

    <!-- H5Player 激活时的窗口状态条（显示当前分屏绑定信息） -->
    <div v-if="useH5Engine && h5Ready" class="hik-h5-footer">
      <div
        v-for="(pane, idx) in visiblePanes"
        :key="`chip-${idx}`"
        class="hik-chip"
        :class="{ 'is-active': activeIndex === idx, 'is-live': !!pane.url }"
        @click="selectPane(idx)"
      >
        <span class="hik-dot" :class="pane.url ? 'is-live' : ''"></span>
        <span class="hik-chip__label">{{ idx + 1 }}: {{ pane.cameraName || '空闲' }}</span>
        <button v-if="pane.url" type="button" class="hik-mini-btn" @click.stop="stopPane(idx)">×</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

const props = defineProps({
  /** 分屏总数：1 | 4 | 9 | 16 */
  splitCount: { type: Number, default: 4 },
  /** 协议：wss | ws | hls */
  protocol: { type: String, default: 'wss' },
  /** 海康 H5Player 静态目录 */
  h5BasePath: { type: String, default: '/h5player' }
})

const emit = defineEmits(['active-change'])

const MAX_PANES = 16
const containerId = `hik-h5-wall-${Math.random().toString(36).slice(2, 9)}`
const stageRef = ref(null)
const isFullscreen = ref(false)
const activeIndex = ref(0)
const h5Ready = ref(false)
const h5LoadFailed = ref(false)

let jsPlugin = null
let resizeObserver = null
const videoEls = new Map()
const hlsInstances = new Map()

const panes = reactive(
  Array.from({ length: MAX_PANES }, () => ({
    cameraIndexCode: '',
    cameraName: '',
    url: '',
    protocol: '',
    streamType: 1,
    mode: 'preview',
    loading: false,
    error: ''
  }))
)

const gridCols = computed(() => {
  if (props.splitCount <= 1) return 1
  if (props.splitCount <= 4) return 2
  if (props.splitCount <= 9) return 3
  return 4
})

const useH5Engine = computed(() => props.protocol === 'wss' || props.protocol === 'ws')
const visiblePanes = computed(() => panes.slice(0, Math.min(Math.max(1, props.splitCount), MAX_PANES)))

function setVideoRef(idx, el) {
  if (el) videoEls.set(idx, el)
  else videoEls.delete(idx)
}

function selectPane(idx) {
  activeIndex.value = idx
  if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_SelectWnd === 'function') {
    try { jsPlugin.JS_SelectWnd(idx) } catch { /* 忽略 */ }
  }
  emit('active-change', { index: idx, pane: { ...panes[idx] } })
}

let h5ScriptPromise = null
function ensureH5PlayerScript(basePath) {
  if (typeof window === 'undefined') return Promise.resolve(false)
  if (window.JSPlugin) return Promise.resolve(true)
  if (h5ScriptPromise) return h5ScriptPromise
  const cleanBase = (basePath || '/h5player').replace(/\/+$/, '')
  h5ScriptPromise = new Promise((resolve) => {
    const script = document.createElement('script')
    script.src = `${cleanBase}/h5player.min.js`
    script.async = true
    script.onload = () => resolve(Boolean(window.JSPlugin))
    script.onerror = () => {
      h5ScriptPromise = null
      resolve(false)
    }
    document.head.appendChild(script)
  })
  return h5ScriptPromise
}

async function initH5PluginIfAvailable() {
  if (!useH5Engine.value || jsPlugin) return
  const loaded = await ensureH5PlayerScript(props.h5BasePath)
  if (!loaded || !window.JSPlugin) {
    h5Ready.value = false
    h5LoadFailed.value = true
    return
  }
  await nextTick()
  const cleanBase = (props.h5BasePath || '/h5player').replace(/\/+$/, '')
  try {
    jsPlugin = new window.JSPlugin({
      szId: containerId,
      szBasePath: cleanBase,
      iMaxSplit: 4,
      iCurrentSplit: gridCols.value,
      openDebug: false,
      oStyle: {
        border: '#2b3240',
        borderSelect: '#3b82f6',
        background: '#0b101b'
      }
    })
    if (typeof jsPlugin.JS_SetWindowControlCallback === 'function') {
      jsPlugin.JS_SetWindowControlCallback({
        windowEventSelect: (winIdx) => {
          activeIndex.value = winIdx
          emit('active-change', { index: winIdx, pane: { ...panes[winIdx] } })
        },
        pluginErrorHandler: (winIdx, errCode) => {
          if (panes[winIdx]) {
            panes[winIdx].error = `H5Player 播放错误（错误码 ${errCode}）`
            panes[winIdx].loading = false
          }
        }
      })
    }
    h5Ready.value = true
    h5LoadFailed.value = false
    await nextTick()
    if (typeof jsPlugin.JS_Resize === 'function') jsPlugin.JS_Resize()
  } catch (e) {
    h5Ready.value = false
    h5LoadFailed.value = true
    console.warn('初始化海康 H5Player 失败:', e)
  }
}

function findTargetPaneIndex() {
  // 优先填入当前选中窗口（若空闲）；否则找第一个空闲窗口；全满则覆盖当前选中窗口
  if (!panes[activeIndex.value]?.url) return activeIndex.value
  const limit = Math.min(props.splitCount, MAX_PANES)
  for (let i = 0; i < limit; i++) {
    if (!panes[i].url) return i
  }
  return activeIndex.value < limit ? activeIndex.value : 0
}

async function attachHlsVideo(idx, url) {
  await nextTick()
  const video = videoEls.get(idx)
  if (!video) return
  destroyHlsInstance(idx)

  if (video.canPlayType('application/vnd.apple.mpegurl')) {
    video.src = url
    video.play().catch(() => {})
    return
  }

  // 若环境已挂载 window.Hls（或后续引入 hls.js），自动接管 MSE 播放
  if (typeof window !== 'undefined' && window.Hls && window.Hls.isSupported()) {
    const hls = new window.Hls({ lowLatencyMode: true })
    hls.loadSource(url)
    hls.attachMedia(video)
    hls.on(window.Hls.Events.MANIFEST_PARSED, () => {
      video.play().catch(() => {})
    })
    hls.on(window.Hls.Events.ERROR, (_evt, data) => {
      if (data?.fatal) {
        panes[idx].error = `HLS 播放异常：${data.details || data.type}`
      }
    })
    hlsInstances.set(idx, hls)
    return
  }

  // 非 Safari 且未加载 hls.js 时仍尝试直挂并给出清晰提示
  video.src = url
  video.play().catch(() => {
    panes[idx].error = '当前浏览器不支持原生 HLS，请切换到 WSS (H5Player) 协议或在前端引入 hls.js'
  })
}

function destroyHlsInstance(idx) {
  const inst = hlsInstances.get(idx)
  if (inst) {
    try { inst.destroy() } catch { /* 忽略 */ }
    hlsInstances.delete(idx)
  }
  const video = videoEls.get(idx)
  if (video) {
    try {
      video.pause()
      video.removeAttribute('src')
      video.load()
    } catch { /* 忽略 */ }
  }
}

async function playStream({
  cameraIndexCode,
  cameraName,
  url,
  protocol,
  streamType = 1,
  mode = 'preview',
  beginTime,
  endTime,
  targetIndex
}) {
  const idx = typeof targetIndex === 'number' ? targetIndex : findTargetPaneIndex()
  activeIndex.value = idx
  const pane = panes[idx]
  pane.cameraIndexCode = cameraIndexCode
  pane.cameraName = cameraName || cameraIndexCode
  pane.url = url
  pane.protocol = protocol || props.protocol
  pane.streamType = streamType
  pane.mode = mode
  pane.loading = true
  pane.error = ''
  emit('active-change', { index: idx, pane: { ...pane } })

  if (pane.protocol === 'wss' || pane.protocol === 'ws') {
    if (!h5Ready.value) {
      await initH5PluginIfAvailable()
    }
    if (jsPlugin && h5Ready.value) {
      try {
        if (mode === 'playback' && beginTime && endTime) {
          await jsPlugin.JS_Play(url, { playURL: url, mode: 1 }, idx, beginTime, endTime)
        } else {
          await jsPlugin.JS_Play(url, { playURL: url, mode: 1 }, idx)
        }
        pane.loading = false
      } catch (err) {
        pane.loading = false
        pane.error = `H5Player 取流失败：${err?.message || err || '请确认 559/WSS 端口映射与证书有效'}`
      }
    } else {
      pane.loading = false
    }
    return idx
  }

  pane.loading = false
  await attachHlsVideo(idx, url)
  return idx
}

async function stopPane(idx) {
  const pane = panes[idx]
  if (!pane) return
  if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_Stop === 'function') {
    try { await jsPlugin.JS_Stop(idx) } catch { /* 忽略 */ }
  }
  destroyHlsInstance(idx)
  Object.assign(pane, {
    cameraIndexCode: '',
    cameraName: '',
    url: '',
    protocol: '',
    streamType: 1,
    mode: 'preview',
    loading: false,
    error: ''
  })
  if (idx === activeIndex.value) {
    emit('active-change', { index: idx, pane: { ...pane } })
  }
}

async function stopAll() {
  if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_StopRealPlayAll === 'function') {
    try { await jsPlugin.JS_StopRealPlayAll() } catch { /* 忽略 */ }
  }
  for (let i = 0; i < MAX_PANES; i++) {
    destroyHlsInstance(i)
    Object.assign(panes[i], {
      cameraIndexCode: '',
      cameraName: '',
      url: '',
      protocol: '',
      streamType: 1,
      mode: 'preview',
      loading: false,
      error: ''
    })
  }
  emit('active-change', { index: activeIndex.value, pane: { ...panes[activeIndex.value] } })
}

async function captureActive() {
  const idx = activeIndex.value
  const pane = panes[idx]
  if (!pane?.url) {
    ElMessage.warning('当前选中窗口暂无正在播放的画面')
    return
  }
  const fileName = `${pane.cameraName || 'camera'}_${Date.now()}`
  if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_CapturePicture === 'function') {
    try {
      await jsPlugin.JS_CapturePicture(idx, fileName, 'JPEG')
      ElMessage.success('抓图已保存到本地下载')
      return
    } catch (e) {
      ElMessage.error(`抓图失败：${e?.message || e}`)
      return
    }
  }
  const video = videoEls.get(idx)
  if (!video || !video.videoWidth) {
    ElMessage.warning('当前画面尚未就绪，暂无法抓图')
    return
  }
  try {
    const canvas = document.createElement('canvas')
    canvas.width = video.videoWidth
    canvas.height = video.videoHeight
    canvas.getContext('2d').drawImage(video, 0, 0)
    const link = document.createElement('a')
    link.download = `${fileName}.jpg`
    link.href = canvas.toDataURL('image/jpeg', 0.92)
    link.click()
    ElMessage.success('抓图已导出')
  } catch {
    ElMessage.warning('跨域流限制导致 Canvas 抓图不可用，建议使用 H5Player 模式')
  }
}

function toggleFullscreen() {
  const el = stageRef.value
  if (!el) return
  if (!document.fullscreenElement) {
    el.requestFullscreen?.().catch(() => {})
  } else {
    document.exitFullscreen?.().catch(() => {})
  }
}

function getActivePane() {
  return { index: activeIndex.value, ...panes[activeIndex.value] }
}

function handleFullscreenChange() {
  isFullscreen.value = document.fullscreenElement === stageRef.value
  nextTick(() => {
    if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_Resize === 'function') {
      try { jsPlugin.JS_Resize() } catch { /* 忽略 */ }
    }
  })
}

watch(gridCols, (cols) => {
  if (activeIndex.value >= props.splitCount) {
    activeIndex.value = 0
  }
  if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_ArrangeWindow === 'function') {
    try { jsPlugin.JS_ArrangeWindow(cols) } catch { /* 忽略 */ }
  }
})

watch(() => props.protocol, async () => {
  if (useH5Engine.value && !h5Ready.value) {
    await initH5PluginIfAvailable()
  }
})

onMounted(async () => {
  document.addEventListener('fullscreenchange', handleFullscreenChange)
  if (useH5Engine.value) {
    await initH5PluginIfAvailable()
  }
  if (typeof ResizeObserver !== 'undefined' && stageRef.value) {
    resizeObserver = new ResizeObserver(() => {
      if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_Resize === 'function') {
        try { jsPlugin.JS_Resize() } catch { /* 忽略 */ }
      }
    })
    resizeObserver.observe(stageRef.value)
  }
})

onDeactivated(() => {
  stopAll()
})

onBeforeUnmount(() => {
  document.removeEventListener('fullscreenchange', handleFullscreenChange)
  resizeObserver?.disconnect()
  stopAll()
  if (jsPlugin) {
    try { jsPlugin.JS_DestroyWorker?.() } catch { /* 忽略 */ }
    jsPlugin = null
  }
})

defineExpose({
  playStream,
  stopPane,
  stopAll,
  captureActive,
  toggleFullscreen,
  getActivePane,
  h5Ready,
  h5LoadFailed
})
</script>

<style scoped>
.hik-stage {
  position: relative;
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-height: 520px;
  background: #0b101b;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid #1f2937;
}
.hik-stage.is-fullscreen {
  border-radius: 0;
  min-height: 100vh;
}
.hik-h5-canvas {
  flex: 1;
  width: 100%;
  min-height: 480px;
  background: #0b101b;
}
.hik-grid {
  flex: 1;
  display: grid;
  gap: 2px;
  background: #1f2937;
  min-height: 520px;
}
.hik-pane {
  display: flex;
  flex-direction: column;
  background: #0b101b;
  border: 2px solid transparent;
  min-height: 180px;
  cursor: pointer;
}
.hik-pane.is-active {
  border-color: #3b82f6;
}
.hik-pane__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 5px 10px;
  background: rgba(15, 23, 42, 0.92);
  color: #e2e8f0;
  font-size: 12px;
  border-bottom: 1px solid #1e293b;
}
.hik-pane__title {
  display: flex;
  align-items: center;
  gap: 6px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.hik-pane__actions {
  display: flex;
  align-items: center;
  gap: 6px;
}
.hik-pane__body {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  position: relative;
  overflow: hidden;
}
.hik-video {
  width: 100%;
  height: 100%;
  object-fit: contain;
  background: #000;
}
.hik-empty {
  padding: 16px;
  text-align: center;
  color: #64748b;
  font-size: 12px;
  line-height: 1.6;
  max-width: 92%;
}
.hik-empty.is-error {
  color: #fca5a5;
}
.hik-empty.is-warn {
  color: #fde68a;
}
.hik-empty__title {
  font-weight: 600;
  margin-bottom: 6px;
}
.hik-empty__hint code {
  background: rgba(255, 255, 255, 0.1);
  padding: 1px 5px;
  border-radius: 3px;
}
.hik-url-box {
  margin-top: 8px;
  padding: 6px 8px;
  border-radius: 4px;
  background: rgba(15, 23, 42, 0.9);
  border: 1px solid #334155;
  color: #93c5fd;
  font-family: monospace;
  font-size: 11px;
  word-break: break-all;
  user-select: all;
}
.hik-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #475569;
  flex-shrink: 0;
}
.hik-dot.is-live {
  background: #22c55e;
  box-shadow: 0 0 6px #22c55e;
}
.hik-badge {
  padding: 1px 6px;
  border-radius: 3px;
  background: #1d4ed8;
  color: #eff6ff;
  font-size: 11px;
}
.hik-mini-btn {
  border: 0;
  background: transparent;
  color: #94a3b8;
  font-size: 15px;
  line-height: 1;
  cursor: pointer;
  padding: 0 3px;
}
.hik-mini-btn:hover {
  color: #f87171;
}
.hik-h5-footer {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 6px 10px;
  background: #0f172a;
  border-top: 1px solid #1e293b;
}
.hik-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 8px;
  border-radius: 4px;
  background: #1e293b;
  color: #cbd5e1;
  font-size: 12px;
  cursor: pointer;
  border: 1px solid transparent;
}
.hik-chip.is-active {
  border-color: #3b82f6;
  color: #fff;
}
.hik-chip__label {
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
