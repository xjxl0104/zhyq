<template>
  <el-dialog
    :model-value="modelValue"
    :title="dialogTitle"
    width="960px"
    top="4vh"
    destroy-on-close
    append-to-body
    @update:model-value="onVisibleChange"
  >
    <div v-loading="loading" class="preview-body">
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />

      <template v-else-if="kind === 'image' && blobUrl">
        <div class="img-toolbar">
          <el-button size="small" @click="zoom = Math.max(0.4, +(zoom - 0.2).toFixed(2))">缩小</el-button>
          <span class="zoom-txt">{{ Math.round(zoom * 100) }}%</span>
          <el-button size="small" @click="zoom = Math.min(3, +(zoom + 0.2).toFixed(2))">放大</el-button>
          <el-button size="small" @click="rotate = (rotate + 90) % 360">旋转 90°</el-button>
          <el-button size="small" @click="resetTransform">重置</el-button>
        </div>
        <div class="img-stage">
          <img
            :src="blobUrl"
            :alt="displayName"
            class="preview-img"
            :style="{ transform: `scale(${zoom}) rotate(${rotate}deg)` }"
          />
        </div>
      </template>

      <template v-else-if="kind === 'pdf' && blobUrl">
        <iframe class="preview-pdf" :src="blobUrl" />
      </template>

      <div v-else-if="!loading && file" class="unsupported-box">
        <div class="unsupported-name">{{ displayName }}</div>
        <p class="unsupported-tip">当前文件格式（{{ extLabel }}）暂不支持浏览器内直接预览，请下载后使用本地软件打开。</p>
        <el-button v-if="file.id" type="primary" @click="downloadCurrent">下载文件</el-button>
      </div>
    </div>

    <template #footer>
      <el-button v-if="kind === 'pdf' && blobUrl" @click="openInNewTab">新窗口打开</el-button>
      <el-button v-if="file?.id" type="primary" plain @click="downloadCurrent">下载原文件</el-button>
      <el-button @click="onVisibleChange(false)">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { fileApi } from '@/api/file'
import { startFileDownload } from '@/utils/fileDownload'

const props = defineProps({
  modelValue: Boolean,
  /** 支持两种形态：已上传 SysFile ({ id, originalName, contentType, ext }) 或本地 File ({ localFile, originalName }) */
  file: { type: Object, default: null }
})
const emit = defineEmits(['update:modelValue'])

const loading = ref(false)
const error = ref('')
const blobUrl = ref('')
const kind = ref('other')
const zoom = ref(1)
const rotate = ref(0)
let seq = 0

const displayName = computed(() => props.file?.originalName || props.file?.name || '附件预览')
const dialogTitle = computed(() => `资料预览 - ${displayName.value}`)
const extLabel = computed(() => {
  const n = displayName.value
  const dot = n.lastIndexOf('.')
  return dot >= 0 ? n.slice(dot).toLowerCase() : (props.file?.ext ? `.${props.file.ext}` : '未知格式')
})

function detectKind(file, contentType = '') {
  const name = (file?.originalName || file?.name || '').toLowerCase()
  const mime = (contentType || file?.contentType || file?.localFile?.type || '').toLowerCase()
  if (mime.startsWith('image/') || /\.(jpg|jpeg|png|gif|webp|bmp|svg)$/.test(name)) return 'image'
  if (mime === 'application/pdf' || /\.pdf$/.test(name)) return 'pdf'
  return 'other'
}

function revokeUrl() {
  if (blobUrl.value) {
    URL.revokeObjectURL(blobUrl.value)
    blobUrl.value = ''
  }
}

function resetTransform() {
  zoom.value = 1
  rotate.value = 0
}

async function loadPreview() {
  const current = ++seq
  revokeUrl()
  resetTransform()
  error.value = ''
  kind.value = 'other'
  const f = props.file
  if (!props.modelValue || !f) return

  const initialKind = detectKind(f)
  if (f.localFile instanceof Blob) {
    kind.value = initialKind
    if (initialKind === 'image' || initialKind === 'pdf') {
      const typed = initialKind === 'pdf'
        ? new Blob([f.localFile], { type: 'application/pdf' })
        : f.localFile
      blobUrl.value = URL.createObjectURL(typed)
    }
    return
  }

  if (!f.id) return
  if (initialKind === 'other') {
    kind.value = 'other'
    return
  }

  loading.value = true
  try {
    const res = await fileApi.download(f.id)
    if (current !== seq || !props.modelValue) return
    const rawBlob = res?.data instanceof Blob ? res.data : new Blob([res])
    const respType = res?.headers?.['content-type'] || rawBlob.type || f.contentType || ''
    const resolved = detectKind(f, respType)
    kind.value = resolved
    if (resolved === 'pdf') {
      blobUrl.value = URL.createObjectURL(new Blob([rawBlob], { type: 'application/pdf' }))
    } else if (resolved === 'image') {
      blobUrl.value = URL.createObjectURL(rawBlob)
    }
  } catch (e) {
    if (current === seq) error.value = e?.message || '预览文件加载失败，请重试或直接下载查看'
  } finally {
    if (current === seq) loading.value = false
  }
}

watch(() => [props.modelValue, props.file?.id, props.file?.localFile], () => {
  if (props.modelValue && props.file) loadPreview()
  else { seq++; revokeUrl(); error.value = '' }
}, { immediate: true })

onBeforeUnmount(() => { seq++; revokeUrl() })

function onVisibleChange(v) {
  emit('update:modelValue', v)
}

function openInNewTab() {
  if (blobUrl.value) window.open(blobUrl.value, '_blank', 'noopener')
}

async function downloadCurrent() {
  if (!props.file?.id) return
  try {
    await startFileDownload(props.file.id, displayName.value)
  } catch (e) {
    ElMessage.error(e?.message || '下载失败')
  }
}
</script>

<style scoped>
.preview-body { min-height: 240px; }
.img-toolbar {
  display: flex; align-items: center; justify-content: center; gap: 8px; flex-wrap: wrap;
  margin-bottom: 10px;
}
.zoom-txt { font-size: 12px; color: var(--el-text-color-secondary); min-width: 42px; text-align: center; }
.img-stage {
  display: flex; align-items: center; justify-content: center;
  max-height: 74vh; overflow: auto;
  background: var(--el-fill-color-light);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px; padding: 16px;
}
.preview-img {
  max-width: 100%; max-height: 70vh; object-fit: contain;
  transition: transform 0.15s ease; transform-origin: center center;
}
.preview-pdf {
  width: 100%; height: 75vh;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px; background: #fff;
}
.unsupported-box {
  text-align: center; padding: 48px 20px;
}
.unsupported-name { font-size: 15px; font-weight: 600; margin-bottom: 8px; word-break: break-all; }
.unsupported-tip { font-size: 13px; color: var(--el-text-color-secondary); margin-bottom: 16px; }
@media (max-width: 767px) {
  .img-stage { max-height: 58dvh; padding: 8px; }
  .preview-img { max-height: 54dvh; }
  .preview-pdf { height: 60dvh; }
  .unsupported-box { padding: 28px 12px; }
}
</style>
