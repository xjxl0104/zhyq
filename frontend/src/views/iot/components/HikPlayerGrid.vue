<template>
  <div ref="stageRef" class="hik-stage" :class="{ 'is-fullscreen': isFullscreen }">
    <!-- 海康官方 H5Player 容器（WSS / WS 模式且 SDK 就绪时使用） -->
    <div
      v-show="useH5Engine && h5Ready"
      :id="containerId"
      class="hik-h5-canvas"
    ></div>

    <!-- 多宫格网格（支持内置 WebCodecs 硬件解码 / go2rtc Relay / HLS，及 H5Player 未安装兜底） -->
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
            <span v-if="pane.metaText" class="hik-meta">{{ pane.metaText }}</span>
            <span class="hik-badge">{{ pane.mode === 'playback' ? '回放' : (pane.streamType === 0 ? '高清' : '流畅') }}</span>
            <button type="button" class="hik-mini-btn" title="停止该路" @click.stop="stopPane(idx)">×</button>
          </div>
        </div>

        <div class="hik-pane__body">
          <!-- 内置 RTSP->WebCodecs 实时画布 -->
          <canvas
            v-if="pane.url && pane.protocol === 'bridge'"
            :ref="(el) => setCanvasRef(idx, el)"
            class="hik-canvas"
          ></canvas>

          <!-- 原生 HTML5 Video（Relay fMP4 / HLS） -->
          <video
            v-else-if="pane.url && !useH5Engine"
            :ref="(el) => setVideoRef(idx, el)"
            class="hik-video"
            autoplay
            muted
            playsinline
            controls
          ></video>

          <div v-if="pane.loading" class="hik-overlay">
            正在按需拉取实时视频流…
          </div>

          <div v-else-if="pane.error" class="hik-overlay is-error">
            <div>{{ pane.error }}</div>
            <div v-if="pane.url && pane.protocol !== 'bridge'" class="hik-url-box">{{ pane.url }}</div>
          </div>

          <div v-else-if="useH5Engine && !h5Ready && pane.url" class="hik-empty is-warn">
            <div class="hik-empty__title">已拿到海康 WSS 流地址，等待加载 H5Player 解码库</div>
            <div class="hik-empty__hint">
              请切换顶部协议为 <strong>内置直通 (免插件)</strong> 立即播放，或将海康官方 H5Player 资源放入
              <code>frontend/public{{ h5BasePath }}/</code>。
            </div>
            <div class="hik-url-box">{{ pane.url }}</div>
          </div>

          <div v-else-if="!pane.url" class="hik-empty">
            <span>点击左侧监控点即可按需取流（未点击不占带宽）</span>
          </div>
        </div>
      </div>
    </div>

    <!-- H5Player 激活时的窗口状态条 -->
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
  /** 协议：bridge | relay | wss | ws | hlss | hls */
  protocol: { type: String, default: 'bridge' },
  /** 海康 H5Player 静态目录 */
  h5BasePath: { type: String, default: '/h5player' }
})

const emit = defineEmits(['active-change'])

const MAX_PANES = 16
const FRAME_MAGIC = 0x5A
const CODEC_H264 = 1
const CODEC_H265 = 2

const containerId = `hik-h5-wall-${Math.random().toString(36).slice(2, 9)}`
const stageRef = ref(null)
const isFullscreen = ref(false)
const activeIndex = ref(0)
const h5Ready = ref(false)
const h5LoadFailed = ref(false)

let jsPlugin = null
let resizeObserver = null
const videoEls = new Map()
const canvasEls = new Map()
const hlsInstances = new Map()
const bridgeSessions = new Map()

const panes = reactive(
  Array.from({ length: MAX_PANES }, () => ({
    cameraIndexCode: '',
    cameraName: '',
    url: '',
    protocol: '',
    streamType: 1,
    mode: 'preview',
    metaText: '',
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

function setCanvasRef(idx, el) {
  if (el) canvasEls.set(idx, el)
  else canvasEls.delete(idx)
}

function selectPane(idx) {
  activeIndex.value = idx
  if (jsPlugin && h5Ready.value && typeof jsPlugin.JS_SelectWnd === 'function') {
    try { jsPlugin.JS_SelectWnd(idx) } catch { /* 忽略 */ }
  }
  emit('active-change', { index: idx, pane: { ...panes[idx] } })
}

// ===== WebCodecs 内置 RTSP 帧流解码引擎（原生硬件解码 H.265 / H.264，免插件） =====
function stripEmulationBytes(bytes) {
  const out = []
  for (let i = 0; i < bytes.length; i++) {
    if (i >= 2 && bytes[i] === 0x03 && bytes[i - 1] === 0x00 && bytes[i - 2] === 0x00) {
      continue
    }
    out.push(bytes[i])
  }
  return new Uint8Array(out)
}

function reverseBits32(n) {
  let r = 0
  for (let i = 0; i < 32; i++) {
    r = (r << 1) | ((n >>> i) & 1)
  }
  return r >>> 0
}

function parseCodecCandidates(codecType, annexB) {
  // 扫描 Annex-B 中的 SPS NAL（00 00 00 01 后）动态构造精确的 WebCodecs codec 字符串
  const nals = []
  let start = -1
  for (let i = 0; i <= annexB.length - 4; i++) {
    if (annexB[i] === 0 && annexB[i + 1] === 0 && annexB[i + 2] === 0 && annexB[i + 3] === 1) {
      if (start >= 0) nals.push(annexB.subarray(start, i))
      start = i + 4
      i += 3
    }
  }
  if (start >= 0 && start < annexB.length) nals.push(annexB.subarray(start))

  if (codecType === CODEC_H265) {
    const candidates = []
    for (const nal of nals) {
      if (nal.length < 16) continue
      const nalType = (nal[0] >>> 1) & 0x3F
      if (nalType === 33) {
        const rbsp = stripEmulationBytes(nal.subarray(2))
        if (rbsp.length >= 13) {
          const ptl = rbsp[1]
          const tier = (ptl & 0x20) ? 'H' : 'L'
          const profileIdc = ptl & 0x1F
          const compatRaw = ((rbsp[2] << 24) | (rbsp[3] << 16) | (rbsp[4] << 8) | rbsp[5]) >>> 0
          const compatHex = reverseBits32(compatRaw).toString(16).toUpperCase() || '0'
          const levelIdc = rbsp[12]
          const c0 = rbsp[6].toString(16).toUpperCase().padStart(2, '0')
          candidates.push(`hev1.${profileIdc}.${compatHex}.${tier}${levelIdc}.${c0}`)
          candidates.push(`hev1.${profileIdc}.${compatHex}.${tier}${levelIdc}.B0`)
        }
      }
    }
    candidates.push('hev1.1.6.L90.B0', 'hev1.1.6.L93.B0', 'hev1.1.6.L120.B0', 'hev1.1.6.L150.B0')
    return [...new Set(candidates)]
  }

  const avcCandidates = []
  for (const nal of nals) {
    if (nal.length >= 4 && (nal[0] & 0x1F) === 7) {
      const hex = [nal[1], nal[2], nal[3]].map((b) => b.toString(16).padStart(2, '0')).join('')
      avcCandidates.push(`avc1.${hex}`)
    }
  }
  avcCandidates.push('avc1.42E01E', 'avc1.4D401F', 'avc1.640028')
  return [...new Set(avcCandidates)]
}

async function resolveSupportedDecoderConfig(codecType, firstKeyframe) {
  const candidates = parseCodecCandidates(codecType, firstKeyframe)
  for (const codec of candidates) {
    const cfg = codecType === CODEC_H265
      ? { codec, hardwareAcceleration: 'prefer-hardware', optimizeForLatency: true, hevc: { format: 'annexb' } }
      : { codec, hardwareAcceleration: 'prefer-hardware', optimizeForLatency: true, avc: { format: 'annexb' } }
    try {
      const res = await window.VideoDecoder.isConfigSupported(cfg)
      if (res?.supported) return cfg
    } catch { /* 尝试下一个 */ }
    // 部分浏览器不支持 hevc/avc 扩展字典键，降级测试纯 codec
    try {
      const simple = { codec, optimizeForLatency: true }
      const res2 = await window.VideoDecoder.isConfigSupported(simple)
      if (res2?.supported) return simple
    } catch { /* 忽略 */ }
  }
  return null
}

function stopBridgeSession(idx) {
  const sess = bridgeSessions.get(idx)
  if (!sess) return
  bridgeSessions.delete(idx)
  try { sess.abortController?.abort() } catch { /* 忽略 */ }
  try {
    if (sess.decoder && sess.decoder.state !== 'closed') {
      sess.decoder.close()
    }
  } catch { /* 忽略 */ }
  const canvas = canvasEls.get(idx)
  if (canvas) {
    const ctx = canvas.getContext('2d')
    ctx?.clearRect(0, 0, canvas.width, canvas.height)
  }
}

async function startBridgeStream(idx, streamUrl) {
  stopBridgeSession(idx)
  if (typeof window === 'undefined' || typeof window.VideoDecoder === 'undefined') {
    panes[idx].loading = false
    panes[idx].error = '当前浏览器不支持 WebCodecs（请使用 Chrome/Edge 107+ 或 Safari 16.4+，并确保通过 HTTPS 访问）'
    return
  }

  await nextTick()
  const abortController = new AbortController()
  const session = { abortController, decoder: null, configured: false, waitingKey: true, frameCount: 0 }
  bridgeSessions.set(idx, session)

  const token = localStorage.getItem('zhyq_token')
  try {
    const resp = await fetch(streamUrl, {
      method: 'GET',
      headers: token ? { Authorization: `Bearer ${token}` } : {},
      signal: abortController.signal
    })
    if (!resp.ok || !resp.body) {
      throw new Error(`视频流服务返回 HTTP ${resp.status}`)
    }

    const reader = resp.body.getReader()
    let pending = new Uint8Array(0)

    while (bridgeSessions.get(idx) === session) {
      const { value, done } = await reader.read()
      if (done) break
      if (!value || !value.length) continue

      const merged = new Uint8Array(pending.length + value.length)
      merged.set(pending, 0)
      merged.set(value, pending.length)
      pending = merged

      while (pending.length >= 11) {
        if (pending[0] !== FRAME_MAGIC) {
          // 重新对齐魔数
          const nextMagic = pending.indexOf(FRAME_MAGIC, 1)
          pending = nextMagic >= 0 ? pending.subarray(nextMagic) : new Uint8Array(0)
          continue
        }
        const view = new DataView(pending.buffer, pending.byteOffset, pending.byteLength)
        const codecType = pending[1]
        const isKey = (pending[2] & 1) === 1
        const ptsMs = view.getUint32(3, false)
        const payloadLen = view.getUint32(7, false)
        if (payloadLen <= 0 || payloadLen > 8 * 1024 * 1024) {
          pending = pending.subarray(1)
          continue
        }
        if (pending.length < 11 + payloadLen) {
          break
        }
        const frameData = pending.slice(11, 11 + payloadLen)
        pending = pending.subarray(11 + payloadLen)

        if (!session.configured) {
          if (!isKey) continue
          const decoderCfg = await resolveSupportedDecoderConfig(codecType, frameData)
          if (bridgeSessions.get(idx) !== session) break
          if (!decoderCfg) {
            throw new Error(
              codecType === CODEC_H265
                ? '当前浏览器缺少 H.265 (HEVC) 硬件解码支持，请使用新版 Edge / Chrome / Safari'
                : '当前浏览器不支持该视频编码'
            )
          }
          session.decoder = new window.VideoDecoder({
            output: (videoFrame) => {
              try {
                const canvas = canvasEls.get(idx)
                if (canvas) {
                  if (canvas.width !== videoFrame.displayWidth || canvas.height !== videoFrame.displayHeight) {
                    canvas.width = videoFrame.displayWidth
                    canvas.height = videoFrame.displayHeight
                    panes[idx].metaText = `${codecType === CODEC_H265 ? 'H.265' : 'H.264'} · ${videoFrame.displayWidth}×${videoFrame.displayHeight}`
                  }
                  const ctx = canvas.getContext('2d')
                  ctx?.drawImage(videoFrame, 0, 0, canvas.width, canvas.height)
                }
                panes[idx].loading = false
                session.frameCount++
              } finally {
                videoFrame.close()
              }
            },
            error: (err) => {
              if (bridgeSessions.get(idx) === session) {
                panes[idx].error = `视频解码异常：${err?.message || err}`
                panes[idx].loading = false
              }
            }
          })
          session.decoder.configure(decoderCfg)
          session.configured = true
          session.waitingKey = false
        }

        if (session.decoder && session.decoder.state === 'configured') {
          // 积压超过 6 帧时自动丢弃非关键帧保持超低延迟
          if (!isKey && session.decoder.decodeQueueSize > 6) {
            continue
          }
          session.decoder.decode(new window.EncodedVideoChunk({
            type: isKey ? 'key' : 'delta',
            timestamp: ptsMs * 1000,
            data: frameData
          }))
        }
      }
    }
  } catch (err) {
    if (err?.name !== 'AbortError' && bridgeSessions.get(idx) === session) {
      panes[idx].loading = false
      panes[idx].error = err?.message || '视频流中断，请重新点击预览'
    }
  } finally {
    if (bridgeSessions.get(idx) === session) {
      stopBridgeSession(idx)
    }
  }
}

// ===== 海康 H5Player 动态加载 =====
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
  if (typeof window !== 'undefined' && window.Hls && window.Hls.isSupported()) {
    const hls = new window.Hls({ lowLatencyMode: true })
    hls.loadSource(url)
    hls.attachMedia(video)
    hls.on(window.Hls.Events.MANIFEST_PARSED, () => video.play().catch(() => {}))
    hls.on(window.Hls.Events.ERROR, (_evt, data) => {
      if (data?.fatal) panes[idx].error = `HLS 播放异常：${data.details || data.type}`
    })
    hlsInstances.set(idx, hls)
    return
  }
  video.src = url
  video.play().catch(() => {
    panes[idx].error = '当前浏览器不支持原生 HLS，请切换到「内置直通 (免插件)」协议'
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
  stopBridgeSession(idx)
  destroyHlsInstance(idx)

  const pane = panes[idx]
  pane.cameraIndexCode = cameraIndexCode
  pane.cameraName = cameraName || cameraIndexCode
  pane.url = url
  pane.protocol = protocol || props.protocol
  pane.streamType = streamType
  pane.mode = mode
  pane.metaText = ''
  pane.loading = true
  pane.error = ''
  emit('active-change', { index: idx, pane: { ...pane } })

  if (pane.protocol === 'bridge') {
    startBridgeStream(idx, url)
    return idx
  }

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
        pane.error = `H5Player 取流失败：${err?.message || err || '请确认 6014 端口已映射到公网'}`
      }
    } else {
      pane.loading = false
    }
    return idx
  }

  pane.loading = false
  if (pane.protocol === 'relay') {
    await nextTick()
    const video = videoEls.get(idx)
    if (video) {
      video.src = url
      video.onerror = () => {
        panes[idx].error = 'go2rtc 转发流加载失败，请确认 zhyq-go2rtc 容器在线'
      }
      video.play().catch(() => {})
    }
    return idx
  }

  await attachHlsVideo(idx, url)
  return idx
}

async function stopPane(idx) {
  const pane = panes[idx]
  if (!pane) return
  stopBridgeSession(idx)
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
    metaText: '',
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
    stopBridgeSession(i)
    destroyHlsInstance(i)
    Object.assign(panes[i], {
      cameraIndexCode: '',
      cameraName: '',
      url: '',
      protocol: '',
      streamType: 1,
      mode: 'preview',
      metaText: '',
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
  if (pane.protocol === 'bridge') {
    const canvas = canvasEls.get(idx)
    if (!canvas || !canvas.width) {
      ElMessage.warning('画面尚未首帧解码完成，请稍候')
      return
    }
    const link = document.createElement('a')
    link.download = `${fileName}.jpg`
    link.href = canvas.toDataURL('image/jpeg', 0.92)
    link.click()
    ElMessage.success('抓图已导出')
    return
  }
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
    ElMessage.warning('跨域限制导致 Canvas 抓图不可用')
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
.hik-meta {
  color: #94a3b8;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}
.hik-pane__body {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  position: relative;
  overflow: hidden;
  background: #000;
}
.hik-video,
.hik-canvas {
  width: 100%;
  height: 100%;
  object-fit: contain;
  background: #000;
}
.hik-overlay {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 16px;
  text-align: center;
  background: rgba(11, 16, 27, 0.78);
  color: #cbd5e1;
  font-size: 12px;
  line-height: 1.6;
}
.hik-overlay.is-error {
  color: #fca5a5;
}
.hik-empty {
  padding: 16px;
  text-align: center;
  color: #64748b;
  font-size: 12px;
  line-height: 1.6;
  max-width: 92%;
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
