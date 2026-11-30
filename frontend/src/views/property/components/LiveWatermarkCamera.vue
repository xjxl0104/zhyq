<template>
  <div class="live-cam-wrap">
    <!-- 与物业报修一致的轻量化拍照入口：手机端直接拉起原生后置相机（零卡顿），PC端点击才按需打开摄像头弹窗 -->
    <div class="cam-trigger-box">
      <div class="cam-trigger-info">
        <div class="cam-tip-title">现场即时拍照（自动烧录防伪水印 · 禁止相册选图）</div>
        <div class="cam-tip-sub">
          水印将自动包含：巡检人（{{ watermarkInfo.inspectorLine }}）、区域（{{ watermarkInfo.area }}）、检查内容与实时时间
        </div>
      </div>
      <el-button type="primary" :icon="Camera" :loading="processing" @click="startCapture">
        {{ processing ? '水印处理并上传中...' : '直接拍照（自动加水印）' }}
      </el-button>
    </div>

    <!-- 强制调用原生相机（capture="environment"），不开放相册选图，手机端零视频流卡顿 -->
    <input
      ref="mobileInput"
      type="file"
      accept="image/*"
      capture="environment"
      hidden
      @change="onNativeCaptured"
    />

    <!-- PC 端按需打开轻量摄像头弹窗（不预先常驻拉流） -->
    <el-dialog
      v-model="pcDialogVisible"
      title="现场即时拍照（自动加水印）"
      width="620px"
      append-to-body
      destroy-on-close
      @opened="connectPcCamera"
      @close="stopPcCamera"
    >
      <video ref="videoRef" autoplay muted playsinline class="camera-video" />
      <el-alert v-if="pcError" :title="pcError" type="warning" :closable="false" />
      <template #footer>
        <el-button @click="closePcDialog">取消</el-button>
        <el-button v-if="pcReady" @click="flipCamera">切换镜头</el-button>
        <el-button type="primary" :disabled="!pcReady || processing" :loading="processing" @click="snapPcVideo">
          拍照并上传（自动加水印）
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Camera } from '@element-plus/icons-vue'
import { fileApi } from '@/api/file'
import { routineInspectionApi } from '@/api/property'

const props = defineProps({
  inspectorName: { type: String, default: '' },
  inspectorPosition: { type: String, default: '' },
  inspectorPhone: { type: String, default: '' },
  area: { type: String, default: '' },
  taskTitle: { type: String, default: '' },
  itemName: { type: String, default: '' },
  resultLabel: { type: String, default: '正常' }
})
const emit = defineEmits(['uploaded'])

const mobileInput = ref(null)
const videoRef = ref(null)
const pcDialogVisible = ref(false)
const pcReady = ref(false)
const pcError = ref('')
const processing = ref(false)
const facingMode = ref('environment')

let stream = null
let runToken = 0

const formatLocalNow = (d = new Date()) => {
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

const watermarkInfo = computed(() => {
  const insParts = [props.inspectorName || '现场巡检员', props.inspectorPosition, props.inspectorPhone].filter(Boolean)
  return {
    taskTitle: props.taskTitle || '园区日常巡检',
    itemName: props.itemName || '',
    inspectorLine: insParts.join(' · '),
    area: props.area || '-'
  }
})

function isMobileClient() {
  if (typeof window === 'undefined') return false
  if (window.matchMedia?.('(pointer: coarse)').matches) return true
  return /Android|iPhone|iPad|iPod|Mobile|MicroMessenger/i.test(navigator.userAgent || '')
}

async function fetchAuthoritativeTime() {
  try {
    const res = await routineInspectionApi.serverTime()
    if (res?.now) return res.now
  } catch {}
  return formatLocalNow()
}

function startCapture() {
  if (processing.value) return
  if (isMobileClient()) {
    mobileInput.value?.click()
    return
  }
  pcDialogVisible.value = true
  pcReady.value = false
  pcError.value = ''
}

function stopPcCamera() {
  runToken++
  if (stream) {
    stream.getTracks().forEach((t) => t.stop())
    stream = null
  }
  pcReady.value = false
  if (videoRef.value) videoRef.value.srcObject = null
}

function closePcDialog() {
  pcDialogVisible.value = false
  stopPcCamera()
}

async function connectPcCamera() {
  stopPcCamera()
  const myToken = ++runToken
  pcError.value = ''
  try {
    if (!navigator.mediaDevices?.getUserMedia) throw new Error('unavailable')
    const s = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: { ideal: facingMode.value }, width: { ideal: 1280 }, height: { ideal: 720 } },
      audio: false
    })
    if (myToken !== runToken || !pcDialogVisible.value) {
      s.getTracks().forEach((t) => t.stop())
      return
    }
    stream = s
    await nextTick()
    if (!videoRef.value) return
    videoRef.value.srcObject = stream
    await videoRef.value.play()
    pcReady.value = true
  } catch {
    if (myToken === runToken) {
      stopPcCamera()
      pcError.value = '当前电脑未检测到可用摄像头或未授权访问；请在手机端打开本页直接调用手机相机拍摄。'
    }
  }
}

function flipCamera() {
  facingMode.value = facingMode.value === 'environment' ? 'user' : 'environment'
  connectPcCamera()
}

function drawWatermarkedBlob(sourceEl, srcW, srcH, tsText) {
  const maxW = 1280
  const scale = srcW > maxW ? maxW / srcW : 1
  const w = Math.max(1, Math.round(srcW * scale))
  const h = Math.max(1, Math.round(srcH * scale))
  const canvas = document.createElement('canvas')
  canvas.width = w
  canvas.height = h
  const ctx = canvas.getContext('2d')
  ctx.drawImage(sourceEl, 0, 0, w, h)

  const lines = [
    `【${watermarkInfo.value.taskTitle}】`,
    `巡检内容：${watermarkInfo.value.itemName || '-'}`,
    `巡检区域：${watermarkInfo.value.area}`,
    `巡 检 人：${watermarkInfo.value.inspectorLine}`,
    `拍摄时间：${tsText}   结论：${props.resultLabel || '正常'}`
  ]
  const fontSize = Math.max(14, Math.round(w * 0.019))
  const lineH = Math.round(fontSize * 1.46)
  const padX = Math.round(fontSize * 0.8)
  const padY = Math.round(fontSize * 0.6)
  ctx.font = `600 ${fontSize}px "PingFang SC", "Microsoft YaHei", sans-serif`

  const maxLineW = Math.min(
    w - padX * 2,
    Math.max(...lines.map((l) => ctx.measureText(l).width)) + padX * 2
  )
  const boxH = lines.length * lineH + padY * 2
  const boxX = Math.round(w * 0.02)
  const boxY = Math.max(8, h - boxH - Math.round(h * 0.025))

  ctx.fillStyle = 'rgba(15, 23, 42, 0.72)'
  ctx.fillRect(boxX, boxY, maxLineW, boxH)
  ctx.fillStyle = props.resultLabel === '发现异常' ? '#ef4444' : '#38bdf8'
  ctx.fillRect(boxX, boxY, Math.max(4, Math.round(fontSize * 0.24)), boxH)

  ctx.fillStyle = '#ffffff'
  ctx.textBaseline = 'top'
  lines.forEach((line, idx) => {
    ctx.fillText(line, boxX + padX, boxY + padY + idx * lineH, maxLineW - padX * 1.5)
  })

  return new Promise((resolve, reject) => {
    canvas.toBlob((blob) => {
      if (!blob) reject(new Error('水印图片生成失败'))
      else resolve({ blob, watermarkText: lines.join(' | ') })
    }, 'image/jpeg', 0.84)
  })
}

async function uploadWatermarkedBlob(blob, tsText, watermarkText) {
  const fname = `巡检现场-${Date.now()}.jpg`
  const file = new File([blob], fname, { type: 'image/jpeg' })
  const fd = new FormData()
  fd.append('file', file)
  fd.append('bizType', 'pm_routine_photo')
  const saved = await fileApi.upload(fd)
  const fileId = saved?.id || saved?.fileId
  if (!fileId) throw new Error('上传成功但未返回文件 ID')
  emit('uploaded', {
    fileId,
    url: `/api/file/download/${fileId}`,
    capturedAt: tsText,
    watermark: watermarkText
  })
  ElMessage.success('现场水印照片已自动上传')
}

async function decodeImageSource(file) {
  if (typeof createImageBitmap === 'function') {
    const bmp = await createImageBitmap(file)
    return { source: bmp, width: bmp.width, height: bmp.height, release: () => bmp.close?.() }
  }
  const url = URL.createObjectURL(file)
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.onload = () => resolve({ source: img, width: img.naturalWidth, height: img.naturalHeight, release: () => URL.revokeObjectURL(url) })
    img.onerror = () => { URL.revokeObjectURL(url); reject(new Error('读取拍摄照片失败')) }
    img.src = url
  })
}

async function onNativeCaptured(ev) {
  const file = ev.target.files?.[0]
  ev.target.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) {
    ElMessage.error('请拍摄现场照片')
    return
  }
  processing.value = true
  let decoded = null
  try {
    const [tsText, imgRes] = await Promise.all([fetchAuthoritativeTime(), decodeImageSource(file)])
    decoded = imgRes
    const { blob, watermarkText } = await drawWatermarkedBlob(decoded.source, decoded.width, decoded.height, tsText)
    await uploadWatermarkedBlob(blob, tsText, watermarkText)
  } catch (e) {
    ElMessage.error(e?.message || '拍照水印上传失败，请重拍')
  } finally {
    decoded?.release?.()
    processing.value = false
  }
}

async function snapPcVideo() {
  if (!pcReady.value || !videoRef.value?.videoWidth) return
  processing.value = true
  try {
    const tsText = await fetchAuthoritativeTime()
    const { blob, watermarkText } = await drawWatermarkedBlob(
      videoRef.value, videoRef.value.videoWidth, videoRef.value.videoHeight, tsText
    )
    await uploadWatermarkedBlob(blob, tsText, watermarkText)
    closePcDialog()
  } catch (e) {
    ElMessage.error(e?.message || '拍照上传失败，请重试')
  } finally {
    processing.value = false
  }
}

onBeforeUnmount(stopPcCamera)
</script>

<style scoped>
.live-cam-wrap { width: 100%; }
.cam-trigger-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 14px;
  border-radius: 10px;
  border: 1.5px dashed var(--el-color-primary-light-5);
  background: var(--el-color-primary-light-9);
}
.cam-trigger-info { flex: 1; min-width: 220px; }
.cam-tip-title { font-size: 13px; font-weight: 600; color: var(--el-text-color-primary); margin-bottom: 3px; }
.cam-tip-sub { font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.5; }
.camera-video {
  display: block;
  width: 100%;
  max-height: 54vh;
  background: #0f172a;
  border-radius: 8px;
  margin-bottom: 12px;
}
</style>
