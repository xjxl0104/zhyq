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

// ===== WebCodecs 内置 RTSP 帧流解码引擎（优先 hvc1+hvcC / avc1+avcC 4字节长度前缀，完美兼容 iOS Safari VideoToolbox / Chrome / Edge） =====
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

function splitAnnexBNals(annexB) {
  const nals = []
  let start = -1
  for (let i = 0; i <= annexB.length - 4; i++) {
    if (annexB[i] === 0 && annexB[i + 1] === 0 && annexB[i + 2] === 0 && annexB[i + 3] === 1) {
      if (start >= 0 && i > start) nals.push(annexB.subarray(start, i))
      start = i + 4
      i += 3
    }
  }
  if (start >= 0 && start < annexB.length) nals.push(annexB.subarray(start))
  return nals
}

function buildHvcCBox(vps, sps, pps) {
  if (!vps || !sps || !pps || sps.length < 16) return null
  const rbsp = stripEmulationBytes(sps.subarray(2))
  if (rbsp.length < 13) return null
  const arrays = [
    { type: 32, data: vps },
    { type: 33, data: sps },
    { type: 34, data: pps }
  ]
  let total = 23
  for (const a of arrays) total += 5 + a.data.length
  const buf = new Uint8Array(total)
  buf[0] = 1 // configurationVersion
  buf[1] = rbsp[1] // general_profile_space | tier | profile_idc
  buf.set(rbsp.subarray(2, 13), 2) // compatibility(4) + constraint(6) + level_idc(1)
  buf[13] = 0xF0
  buf[14] = 0x00
  buf[15] = 0xFC
  buf[16] = 0xFD // chromaFormat = 1 (4:2:0)
  buf[17] = 0xF8 // bitDepthLumaMinus8 = 0
  buf[18] = 0xF8 // bitDepthChromaMinus8 = 0
  buf[19] = 0x00
  buf[20] = 0x00
  buf[21] = 0x0F // numTemporalLayers=1, temporalIdNested=1, lengthSizeMinusOne=3 (4-byte length)
  buf[22] = arrays.length
  let off = 23
  for (const a of arrays) {
    buf[off++] = 0x80 | a.type
    buf[off++] = 0x00
    buf[off++] = 0x01
    buf[off++] = (a.data.length >>> 8) & 0xFF
    buf[off++] = a.data.length & 0xFF
    buf.set(a.data, off)
    off += a.data.length
  }
  return buf
}

function buildAvcCBox(sps, pps) {
  if (!sps || !pps || sps.length < 4) return null
  const buf = new Uint8Array(11 + sps.length + pps.length)
  buf[0] = 1
  buf[1] = sps[1]
  buf[2] = sps[2]
  buf[3] = sps[3]
  buf[4] = 0xFF // lengthSizeMinusOne = 3 (4-byte length)
  buf[5] = 0xE1 // 1 SPS
  buf[6] = (sps.length >>> 8) & 0xFF
  buf[7] = sps.length & 0xFF
  buf.set(sps, 8)
  let off = 8 + sps.length
  buf[off++] = 1 // 1 PPS
  buf[off++] = (pps.length >>> 8) & 0xFF
  buf[off++] = pps.length & 0xFF
  buf.set(pps, off)
  return buf
}

function annexBToLengthPrefixed(codecType, annexB) {
  const nals = splitAnnexBNals(annexB).filter((nal) => {
    if (nal.length < 2) return false
    if (codecType === CODEC_H265) {
      const t = (nal[0] >>> 1) & 0x3F
      return t !== 32 && t !== 33 && t !== 34 // 参数集已在 hvcC description 中，仅保留视频帧 NAL
    }
    const t = nal[0] & 0x1F
    return t !== 7 && t !== 8
  })
  let total = 0
  for (const nal of nals) total += 4 + nal.length
  if (total === 0) return null
  const out = new Uint8Array(total)
  const view = new DataView(out.buffer)
  let off = 0
  for (const nal of nals) {
    view.setUint32(off, nal.length, false)
    off += 4
    out.set(nal, off)
    off += nal.length
  }
  return out
}

function parseCodecInfo(codecType, annexB) {
  const nals = splitAnnexBNals(annexB)
  if (codecType === CODEC_H265) {
    let vps = null
    let sps = null
    let pps = null
    for (const nal of nals) {
      if (nal.length < 2) continue
      const t = (nal[0] >>> 1) & 0x3F
      if (t === 32) vps = nal
      else if (t === 33) sps = nal
      else if (t === 34) pps = nal
    }
    const baseSuffixes = []
    if (sps && sps.length >= 16) {
      const rbsp = stripEmulationBytes(sps.subarray(2))
      if (rbsp.length >= 13) {
        const ptl = rbsp[1]
        const tier = (ptl & 0x20) ? 'H' : 'L'
        const profileIdc = ptl & 0x1F
        const compatRaw = ((rbsp[2] << 24) | (rbsp[3] << 16) | (rbsp[4] << 8) | rbsp[5]) >>> 0
        const compatHex = reverseBits32(compatRaw).toString(16).toUpperCase() || '0'
        const levelIdc = rbsp[12]
        const c0 = rbsp[6].toString(16).toUpperCase().padStart(2, '0')
        baseSuffixes.push(`${profileIdc}.${compatHex}.${tier}${levelIdc}.${c0}`)
        baseSuffixes.push(`${profileIdc}.${compatHex}.${tier}${levelIdc}.B0`)
      }
    }
    baseSuffixes.push('1.6.L90.B0', '1.6.L93.B0', '1.6.L120.B0')
    const uniq = [...new Set(baseSuffixes)]
    return {
      description: buildHvcCBox(vps, sps, pps),
      hvccCodecs: uniq.map((s) => `hvc1.${s}`),
      annexbCodecs: uniq.map((s) => `hev1.${s}`)
    }
  }

  let sps = null
  let pps = null
  for (const nal of nals) {
    if (nal.length < 2) continue
    const t = nal[0] & 0x1F
    if (t === 7) sps = nal
    else if (t === 8) pps = nal
  }
  const avcList = []
  if (sps && sps.length >= 4) {
    const hex = [sps[1], sps[2], sps[3]].map((b) => b.toString(16).padStart(2, '0')).join('')
    avcList.push(`avc1.${hex}`)
  }
  avcList.push('avc1.42E01E', 'avc1.4D401F', 'avc1.640028')
  const uniqAvc = [...new Set(avcList)]
  return {
    description: buildAvcCBox(sps, pps),
    hvccCodecs: uniqAvc,
    annexbCodecs: uniqAvc
  }
}

async function resolveSupportedDecoderConfig(codecType, firstKeyframe) {
  const info = parseCodecInfo(codecType, firstKeyframe)
  // 1. 优先尝试 length-prefixed (hvc1+hvcC / avc1+avcC)，这是 iOS Safari VideoToolbox 与 Chrome/Edge 最稳定的原生格式
  if (info.description) {
    for (const codec of info.hvccCodecs) {
      const cfg = {
        codec,
        description: info.description,
        hardwareAcceleration: 'no-preference',
        optimizeForLatency: true
      }
      try {
        const res = await window.VideoDecoder.isConfigSupported(cfg)
        if (res?.supported) return { config: cfg, lengthPrefixed: true }
      } catch { /* 尝试下一个 */ }
    }
  }
  // 2. 兜底尝试 Annex-B
  for (const codec of info.annexbCodecs) {
    const cfg = codecType === CODEC_H265
      ? { codec, optimizeForLatency: true, hevc: { format: 'annexb' } }
      : { codec, optimizeForLatency: true, avc: { format: 'annexb' } }
    try {
      const res = await window.VideoDecoder.isConfigSupported(cfg)
      if (res?.supported) return { config: cfg, lengthPrefixed: false }
    } catch { /* 尝试下一个 */ }
    try {
      const simple = { codec, optimizeForLatency: true }
      const res2 = await window.VideoDecoder.isConfigSupported(simple)
      if (res2?.supported) return { config: simple, lengthPrefixed: false }
    } catch { /* 忽略 */ }
  }
  return null
}

function resetDecoderForRecovery(session) {
  try {
    if (session.decoder && session.decoder.state !== 'closed') {
      session.decoder.close()
    }
  } catch { /* 忽略 */ }
  session.decoder = null
  session.configured = false
  session.waitingKey = true
}

function stopBridgeSession(idx) {
  const sess = bridgeSessions.get(idx)
  if (!sess) return
  bridgeSessions.delete(idx)
  try { sess.abortController?.abort() } catch { /* 忽略 */ }
  resetDecoderForRecovery(sess)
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
  const session = {
    abortController,
    decoder: null,
    configured: false,
    lengthPrefixed: false,
    waitingKey: true,
    frameCount: 0,
    errorTimestamps: []
  }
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
          const resolved = await resolveSupportedDecoderConfig(codecType, frameData)
          if (bridgeSessions.get(idx) !== session) break
          if (!resolved) {
            throw new Error(
              codecType === CODEC_H265
                ? '当前浏览器缺少 H.265 解码支持，请将顶部编码切为 H.264 (全浏览器)'
                : '当前浏览器不支持 WebCodecs H.264 解码，请升级 Chrome / Edge / Safari / Firefox'
            )
          }
          session.lengthPrefixed = resolved.lengthPrefixed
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
                panes[idx].error = ''
                session.frameCount++
              } finally {
                videoFrame.close()
              }
            },
            error: (err) => {
              if (bridgeSessions.get(idx) !== session) return
              // 自动无感重建解码器并在下一个关键帧（约 1 秒后）恢复，避免偶发 VideoToolbox 报错锁死画面
              const nowMs = Date.now()
              session.errorTimestamps = session.errorTimestamps.filter((t) => nowMs - t < 20000)
              session.errorTimestamps.push(nowMs)
              resetDecoderForRecovery(session)
              if (session.errorTimestamps.length >= 6) {
                panes[idx].error = `视频解码连续失败（${err?.message || 'Decoder failure'}），建议减少同时播放画面数`
                panes[idx].loading = false
              }
            }
          })
          session.decoder.configure(resolved.config)
          session.configured = true
          session.waitingKey = false
        }

        if (session.decoder && session.decoder.state === 'configured') {
          // 重要：H.265/H.264 绝不能单独丢弃某帧 P 帧后再喂后续 P 帧（会导致参考帧缺失触发 Decoder failure）
          // 积压超过 12 帧时标记 waitingKey，丢弃整段 GOP 直到下一个关键帧（约 1 秒）干净续播
          if (session.waitingKey) {
            if (!isKey) continue
            session.waitingKey = false
          } else if (!isKey && session.decoder.decodeQueueSize > 12) {
            session.waitingKey = true
            continue
          }

          const chunkBytes = session.lengthPrefixed
            ? annexBToLengthPrefixed(codecType, frameData)
            : frameData
          if (!chunkBytes || !chunkBytes.length) continue

          try {
            session.decoder.decode(new window.EncodedVideoChunk({
              type: isKey ? 'key' : 'delta',
              timestamp: ptsMs * 1000,
              data: chunkBytes
            }))
          } catch {
            resetDecoderForRecovery(session)
          }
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
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.hik-pane__actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.hik-meta {
  color: #94a3b8;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}
@media (max-width: 640px) {
  .hik-meta {
    display: none;
  }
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
