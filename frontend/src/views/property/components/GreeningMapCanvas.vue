<template>
  <div class="gmap-wrap" :class="`mode-${mode}`">
    <!-- 顶部工具条 -->
    <div class="gmap-toolbar">
      <div class="gt-left">
        <el-select
          v-if="plans.length > 0 && mode !== 'readonly'"
          :model-value="activePlanFileId"
          size="small"
          style="width: 210px"
          placeholder="选择室外图纸"
          @change="onSelectPlan"
        >
          <el-option
            v-for="pl in plans"
            :key="pl.fileId"
            :label="pl.isOutdoor ? `🌳 ${pl.label}（室外）` : pl.label"
            :value="pl.fileId"
          />
        </el-select>
        <span v-else-if="activePlanLabel" class="plan-name-chip">{{ activePlanLabel }}</span>

        <template v-if="mode === 'overview'">
          <div class="legend-bar">
            <span v-for="lg in CATEGORY_LEGEND" :key="lg.name" class="lg-item">
              <i class="lg-dot" :style="{ background: lg.color }" />{{ lg.short }}
            </span>
          </div>
          <el-switch v-model="showLabels" size="small" active-text="名称" />
        </template>
        <template v-else-if="mode === 'picker'">
          <el-tag size="small" type="success" effect="plain">已标 {{ pickerPoints.length }} 处</el-tag>
          <el-button v-if="pickerPoints.length" size="small" link type="danger" @click="clearPoints">清空点位</el-button>
        </template>
      </div>

      <div class="gt-right">
        <el-button-group size="small">
          <el-button :disabled="zoom <= 1" @click="stepZoom(1 / STEP)">−</el-button>
          <el-button :disabled="zoom >= MAX_ZOOM" @click="stepZoom(STEP)">＋</el-button>
          <el-button :disabled="zoom === 1 && !pan.x && !pan.y" @click="resetZoom">复位</el-button>
        </el-button-group>
      </div>
    </div>

    <!-- 快捷标点提示条（苗木地图模式） -->
    <div v-if="mode === 'overview' && pinningPlant" class="pinning-banner">
      <div>
        正在为 <strong>{{ pinningPlant.name }}</strong>（{{ pinningPlant.code }}）标点：直接点击图纸落点即可自动保存（可连续标多处）
      </div>
      <el-button size="small" type="success" @click="pinningPlant = null">完成标点</el-button>
    </div>

    <!-- 主体：左侧图纸 +（总览模式右侧定位列表） -->
    <div class="gmap-body" :class="{ 'with-side': mode === 'overview' }">
      <div class="gmap-stage" v-loading="loading">
        <el-alert v-if="error" :title="error" type="warning" :closable="false" />
        <el-empty
          v-else-if="!loading && !imageUrl"
          description="系统暂未上传室外图纸，请先在「建筑管理 → 平面图」上传室外图纸"
          :image-size="64"
        />
        <div
          v-else-if="imageUrl"
          ref="viewportRef"
          class="gmap-viewport"
          :class="{ dragging, clickable: isClickable }"
          @wheel.prevent="onWheel"
          @pointerdown="onPointerDown"
          @dblclick.prevent="onDoubleClick"
        >
          <div
            ref="canvasRef"
            class="gmap-canvas"
            :class="{ animated }"
            :style="canvasStyle"
            @click="onCanvasClick"
            @transitionend="animated = false"
          >
            <img :src="imageUrl" alt="园区室外图纸" draggable="false" @error="error = '室外图纸无法显示'" />

            <!-- Picker / Readonly 模式点位 -->
            <template v-if="mode !== 'overview'">
              <div
                v-for="(pt, idx) in pickerPoints"
                :key="idx"
                class="plant-pin picker-pin"
                :style="pinStyle(pt.x, pt.y)"
                @click.stop
              >
                <span class="pin-bubble" :style="{ background: '#16a34a' }">{{ idx + 1 }}</span>
                <span v-if="plantLabel" class="pin-label">{{ plantLabel }}{{ pickerPoints.length > 1 ? `#${idx + 1}` : '' }}</span>
                <button
                  v-if="mode === 'picker'"
                  type="button"
                  class="pin-del"
                  title="删除该点位"
                  @click.stop="removePoint(idx)"
                >×</button>
              </div>
            </template>

            <!-- Overview 总览模式：所有筛选苗木点位 -->
            <template v-else>
              <div
                v-for="m in overviewMarkers"
                :key="m.key"
                class="plant-pin"
                :class="{
                  active: activePlant?.id === m.plant.id,
                  alert: m.plant.healthStatus && m.plant.healthStatus !== 'HEALTHY'
                }"
                :style="pinStyle(m.x, m.y)"
                @click.stop="selectMarker(m)"
              >
                <span class="pin-bubble" :style="{ background: m.color }">{{ m.emoji }}</span>
                <span v-if="showLabels || activePlant?.id === m.plant.id" class="pin-label">
                  {{ m.plant.name }}
                </span>
              </div>
            </template>
          </div>

          <!-- 选中苗木悬浮详情卡片（总览模式） -->
          <div v-if="mode === 'overview' && activePlant" class="map-float-card" @pointerdown.stop @click.stop>
            <button type="button" class="mfc-close" @click="activePlant = null">×</button>
            <div class="mfc-top">
              <img v-if="coverUrlFor(activePlant)" :src="coverUrlFor(activePlant)" :alt="activePlant.name" class="mfc-img" />
              <div v-else class="mfc-emoji">{{ categoryEmoji(activePlant.category) }}</div>
              <div class="mfc-meta">
                <div class="mfc-title">
                  <strong>{{ activePlant.name }}</strong>
                  <span class="mfc-code">{{ activePlant.code }}</span>
                </div>
                <div class="mfc-sub">{{ activePlant.category }} · {{ activePlant.zoneName || '未填写位置' }}</div>
                <div class="mfc-tags">
                  <el-tag size="small" :type="healthType(activePlant.healthStatus)" effect="dark">
                    {{ healthText(activePlant.healthStatus) }}
                  </el-tag>
                  <el-tag size="small" effect="plain">{{ activePlant.lightHabit || '喜阳' }}</el-tag>
                  <el-tag size="small" type="info" effect="plain">{{ activePlant.waterHabit || '适中' }}</el-tag>
                </div>
              </div>
            </div>
            <div v-if="activePlant.wateringStd" class="mfc-std">{{ activePlant.wateringStd }}</div>
            <div class="mfc-actions">
              <el-button size="small" type="primary" @click="emit('open-detail', activePlant)">查看档案详情</el-button>
              <el-button size="small" plain @click="startPinning(activePlant)">追加标点</el-button>
              <el-button size="small" plain @click="emit('open-edit', activePlant)">编辑</el-button>
            </div>
          </div>
        </div>
      </div>

      <!-- 总览模式右侧：苗木定位清单（点击居中 / 一键标点） -->
      <div v-if="mode === 'overview'" class="gmap-side">
        <div class="gs-head">
          <strong>地图苗木清单</strong>
          <el-tag size="small" type="success" effect="plain">已定位 {{ locatedPlants.length }} / {{ plants.length }}</el-tag>
        </div>
        <div class="gs-tabs">
          <button type="button" :class="{ on: sideFilter === 'all' }" @click="sideFilter = 'all'">全部 ({{ plants.length }})</button>
          <button type="button" :class="{ on: sideFilter === 'located' }" @click="sideFilter = 'located'">已定位 ({{ locatedPlants.length }})</button>
          <button type="button" :class="{ on: sideFilter === 'unlocated' }" @click="sideFilter = 'unlocated'">未定位 ({{ unlocatedPlants.length }})</button>
        </div>
        <div class="gs-list">
          <div
            v-for="p in sideList"
            :key="p.id"
            class="gs-row"
            :class="{ active: activePlant?.id === p.id, pinning: pinningPlant?.id === p.id }"
            @click="onClickSidePlant(p)"
          >
            <span class="gs-dot" :style="{ background: categoryColor(p.category) }" />
            <div class="gs-info">
              <div class="gs-name">{{ p.name }}</div>
              <div class="gs-loc">{{ p.zoneName || '未填位置' }}</div>
            </div>
            <div class="gs-ops" @click.stop>
              <el-tag v-if="extractPlantPoints(p).length" size="small" type="success" effect="plain">
                {{ extractPlantPoints(p).length }}点
              </el-tag>
              <el-button
                size="small"
                :type="pinningPlant?.id === p.id ? 'success' : 'primary'"
                link
                @click="startPinning(p)"
              >
                {{ pinningPlant?.id === p.id ? '标点中' : (extractPlantPoints(p).length ? '加点' : '标点') }}
              </el-button>
            </div>
          </div>
          <el-empty v-if="!sideList.length" description="暂无苗木" :image-size="48" />
        </div>
      </div>
    </div>

    <!-- Picker 模式下方已标点位标签 -->
    <div v-if="mode === 'picker' && pickerPoints.length" class="picker-points-bar">
      <el-tag
        v-for="(pt, idx) in pickerPoints"
        :key="idx"
        size="small"
        type="success"
        closable
        @close="removePoint(idx)"
      >
        点位 {{ idx + 1 }}（{{ Math.round(pt.x * 100) }}%, {{ Math.round(pt.y * 100) }}%）
      </el-tag>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { fileApi } from '@/api/file'

const CATEGORY_LEGEND = [
  { name: '乔木类', short: '乔木', color: '#15803d', emoji: '🌳' },
  { name: '灌木类', short: '灌木', color: '#0d9488', emoji: '🌿' },
  { name: '地被草坪类', short: '地被', color: '#65a30d', emoji: '🍀' },
  { name: '花境与盆栽植物类', short: '花境', color: '#db2777', emoji: '🌸' }
]

const props = defineProps({
  /** 'picker' | 'overview' | 'readonly' */
  mode: { type: String, default: 'overview' },
  plans: { type: Array, default: () => [] },
  floorId: { type: [Number, String], default: null },
  planFileId: { type: [Number, String], default: null },
  /** picker / readonly 模式使用：[{x, y}] */
  points: { type: Array, default: () => [] },
  plantLabel: { type: String, default: '' },
  /** overview 模式使用 */
  plants: { type: Array, default: () => [] },
  blobUrls: { type: Object, default: () => ({}) }
})

const emit = defineEmits([
  'update:points',
  'update:planFileId',
  'update:floorId',
  'open-detail',
  'open-edit',
  'quick-pin'
])

const viewportRef = ref(null)
const canvasRef = ref(null)
const imageUrl = ref('')
const loading = ref(false)
const error = ref('')
const showLabels = ref(true)
const activePlant = ref(null)
const pinningPlant = ref(null)
const sideFilter = ref('all')

const MIN_ZOOM = 1
const MAX_ZOOM = 6
const STEP = 1.5
const DRAG_THRESHOLD = 4
const zoom = ref(1)
const pan = ref({ x: 0, y: 0 })
const animated = ref(false)
const dragging = ref(false)

const selectedFileId = ref(null)
const activePlanFileId = computed(() => {
  if (selectedFileId.value) return selectedFileId.value
  if (props.planFileId) return Number(props.planFileId)
  if (props.plans?.length) return Number(props.plans[0].fileId)
  return null
})
const activePlanObj = computed(() => props.plans.find((p) => Number(p.fileId) === Number(activePlanFileId.value)) || null)
const activePlanLabel = computed(() => activePlanObj.value?.label || '')

const pickerPoints = computed(() => Array.isArray(props.points) ? props.points : [])
const isClickable = computed(() => props.mode === 'picker' || (props.mode === 'overview' && !!pinningPlant.value))

function categoryColor(cat) {
  return CATEGORY_LEGEND.find((c) => c.name === cat)?.color || '#15803d'
}
function categoryEmoji(cat) {
  return CATEGORY_LEGEND.find((c) => c.name === cat)?.emoji || '🌱'
}
function healthType(st) {
  if (st === 'PEST_ALERT' || st === 'WEAK') return 'danger'
  if (st === 'ATTENTION') return 'warning'
  return 'success'
}
function healthText(st) {
  if (st === 'PEST_ALERT') return '病虫害预警'
  if (st === 'WEAK') return '衰弱/枯萎'
  if (st === 'ATTENTION') return '需关注'
  return '健康生长'
}

function extractPlantPoints(plant) {
  if (!plant) return []
  const pts = []
  if (plant.mapPointsJson) {
    try {
      const arr = JSON.parse(plant.mapPointsJson)
      if (Array.isArray(arr)) {
        for (const it of arr) {
          if (it && it.x != null && it.y != null) {
            pts.push({ x: Number(it.x), y: Number(it.y), label: it.label || '' })
          }
        }
      }
    } catch { /* ignore */ }
  }
  if (!pts.length && plant.mapX != null && plant.mapY != null) {
    pts.push({ x: Number(plant.mapX), y: Number(plant.mapY) })
  }
  return pts
}

const locatedPlants = computed(() => props.plants.filter((p) => extractPlantPoints(p).length > 0))
const unlocatedPlants = computed(() => props.plants.filter((p) => extractPlantPoints(p).length === 0))
const sideList = computed(() => {
  if (sideFilter.value === 'located') return locatedPlants.value
  if (sideFilter.value === 'unlocated') return unlocatedPlants.value
  return props.plants
})

const overviewMarkers = computed(() => {
  const list = []
  const curFileId = activePlanFileId.value
  for (const p of props.plants) {
    if (curFileId && p.mapPlanFileId && Number(p.mapPlanFileId) !== Number(curFileId)) continue
    const pts = extractPlantPoints(p)
    const color = categoryColor(p.category)
    const emoji = categoryEmoji(p.category)
    pts.forEach((pt, idx) => {
      list.push({
        key: `${p.id}-${idx}`,
        plant: p,
        x: pt.x,
        y: pt.y,
        color,
        emoji
      })
    })
  }
  return list
})

function coverUrlFor(plant) {
  if (!plant) return ''
  let fid = plant.coverPhotoFileId
  if (!fid && plant.photoUrlsJson) {
    try {
      const arr = JSON.parse(plant.photoUrlsJson)
      if (Array.isArray(arr) && arr[0]) fid = arr[0].fileId || arr[0].id
    } catch { /* ignore */ }
  }
  return fid ? props.blobUrls?.[fid] || '' : ''
}

function onSelectPlan(fileId) {
  selectedFileId.value = Number(fileId)
  const pl = props.plans.find((x) => Number(x.fileId) === Number(fileId))
  emit('update:planFileId', pl ? pl.fileId : fileId)
  emit('update:floorId', pl ? pl.floorId : null)
}

watch(() => props.planFileId, (val) => {
  if (val) selectedFileId.value = Number(val)
}, { immediate: true })

// 加载室外图纸图片 Blob
let loadGen = 0
function releaseImage() {
  if (imageUrl.value) URL.revokeObjectURL(imageUrl.value)
  imageUrl.value = ''
}
function resetView() {
  zoom.value = 1
  pan.value = { x: 0, y: 0 }
}

watch(activePlanFileId, async (fid) => {
  const gen = ++loadGen
  releaseImage()
  error.value = ''
  resetView()
  if (!fid) {
    loading.value = false
    return
  }
  loading.value = true
  try {
    const res = await fileApi.download(fid)
    if (gen !== loadGen) return
    const blob = res?.data instanceof Blob ? res.data : res
    if (!(blob instanceof Blob)) throw new Error('无效图纸文件')
    imageUrl.value = URL.createObjectURL(blob)
  } catch {
    if (gen === loadGen) error.value = '室外图纸加载失败，请稍后重试'
  } finally {
    if (gen === loadGen) loading.value = false
  }
}, { immediate: true })

const canvasStyle = computed(() => ({
  transform: `translate(${pan.value.x}px, ${pan.value.y}px) scale(${zoom.value})`
}))
function pinStyle(x, y) {
  return {
    left: `${x * 100}%`,
    top: `${y * 100}%`,
    '--pin-scale': 1 / zoom.value
  }
}

function clampPan(x, y, scale) {
  const view = viewportRef.value
  const base = canvasRef.value
  if (!view || !base) return { x, y }
  const minX = Math.min(0, view.clientWidth - base.offsetWidth * scale)
  const minY = Math.min(0, view.clientHeight - base.offsetHeight * scale)
  return { x: Math.min(0, Math.max(minX, x)), y: Math.min(0, Math.max(minY, y)) }
}

function zoomAt(factor, clientX, clientY) {
  const view = viewportRef.value
  if (!view) return
  const rect = view.getBoundingClientRect()
  const px = clientX == null ? rect.width / 2 : clientX - rect.left
  const py = clientY == null ? rect.height / 2 : clientY - rect.top
  const next = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, zoom.value * factor))
  const k = next / zoom.value
  pan.value = clampPan(px - (px - pan.value.x) * k, py - (py - pan.value.y) * k, next)
  zoom.value = next
}
function stepZoom(factor) { animated.value = true; zoomAt(factor) }
function resetZoom() { animated.value = true; resetView() }
function centerOn(x, y) {
  const view = viewportRef.value
  const base = canvasRef.value
  if (!view || !base) return
  animated.value = true
  const scale = Math.max(zoom.value, 2.2)
  zoom.value = scale
  pan.value = clampPan(view.clientWidth / 2 - x * base.offsetWidth * scale, view.clientHeight / 2 - y * base.offsetHeight * scale, scale)
}

function onWheel(e) {
  if (!imageUrl.value) return
  animated.value = false
  zoomAt(Math.exp(-e.deltaY * 0.0015), e.clientX, e.clientY)
}
function onDoubleClick(e) {
  if (isClickable.value) return
  animated.value = true
  zoomAt(1.8, e.clientX, e.clientY)
}

const pointers = new Map()
let gesture = null
let suppressClick = false
function onPointerDown(e) {
  if (!imageUrl.value || (e.pointerType === 'mouse' && e.button !== 0)) return
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })
  if (pointers.size === 1) {
    window.addEventListener('pointermove', onPointerMove)
    window.addEventListener('pointerup', onPointerUp)
    window.addEventListener('pointercancel', onPointerUp)
  }
  beginGesture()
}
function beginGesture() {
  const [a, b] = [...pointers.values()]
  animated.value = false
  if (b) gesture = { type: 'pinch', distance: Math.hypot(a.x - b.x, a.y - b.y), moved: true }
  else if (a) gesture = { type: 'pan', startX: a.x, startY: a.y, origin: { ...pan.value }, moved: gesture?.moved || false }
}
function onPointerMove(e) {
  if (!pointers.has(e.pointerId) || !gesture) return
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })
  const [a, b] = [...pointers.values()]
  if (gesture.type === 'pinch' && b) {
    const dist = Math.hypot(a.x - b.x, a.y - b.y)
    if (gesture.distance > 0) zoomAt(dist / gesture.distance, (a.x + b.x) / 2, (a.y + b.y) / 2)
    gesture.distance = dist
    return
  }
  const dx = a.x - gesture.startX
  const dy = a.y - gesture.startY
  if (!gesture.moved && Math.hypot(dx, dy) < DRAG_THRESHOLD) return
  gesture.moved = true
  dragging.value = true
  pan.value = clampPan(gesture.origin.x + dx, gesture.origin.y + dy, zoom.value)
}
function onPointerUp(e) {
  pointers.delete(e.pointerId)
  if (gesture?.moved) suppressClick = true
  if (pointers.size) { beginGesture(); return }
  endGesture()
  setTimeout(() => { suppressClick = false })
}
function endGesture() {
  pointers.clear()
  gesture = null
  dragging.value = false
  window.removeEventListener('pointermove', onPointerMove)
  window.removeEventListener('pointerup', onPointerUp)
  window.removeEventListener('pointercancel', onPointerUp)
}

function onCanvasClick(e) {
  if (suppressClick) { suppressClick = false; return }
  if (!imageUrl.value || error.value) return
  const rect = e.currentTarget.getBoundingClientRect()
  if (!rect.width || !rect.height) return
  const x = Number(Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)).toFixed(6))
  const y = Number(Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height)).toFixed(6))

  if (props.mode === 'picker') {
    const pl = activePlanObj.value
    if (pl) {
      emit('update:planFileId', pl.fileId)
      emit('update:floorId', pl.floorId)
    }
    emit('update:points', [...pickerPoints.value, { x, y }])
    return
  }

  if (props.mode === 'overview' && pinningPlant.value) {
    const pl = activePlanObj.value
    const existing = extractPlantPoints(pinningPlant.value)
    const nextPoints = [...existing, { x, y }]
    emit('quick-pin', {
      plant: pinningPlant.value,
      floorId: pl?.floorId ?? null,
      planFileId: pl?.fileId ?? activePlanFileId.value,
      points: nextPoints
    })
  }
}

function removePoint(idx) {
  const next = pickerPoints.value.filter((_, i) => i !== idx)
  emit('update:points', next)
}
function clearPoints() {
  emit('update:points', [])
}

function selectMarker(m) {
  activePlant.value = m.plant
}
function startPinning(plant) {
  pinningPlant.value = pinningPlant.value?.id === plant.id ? null : plant
  if (pinningPlant.value) activePlant.value = null
}
function onClickSidePlant(plant) {
  const pts = extractPlantPoints(plant)
  if (pts.length) {
    activePlant.value = plant
    centerOn(pts[0].x, pts[0].y)
  } else {
    startPinning(plant)
  }
}

watch(() => props.plants, (list) => {
  if (pinningPlant.value) {
    const fresh = (list || []).find((p) => p.id === pinningPlant.value.id)
    if (fresh) pinningPlant.value = fresh
  }
  if (activePlant.value) {
    const fresh = (list || []).find((p) => p.id === activePlant.value.id)
    activePlant.value = fresh || null
  }
})

onBeforeUnmount(() => {
  loadGen++
  releaseImage()
  endGesture()
})
</script>

<style scoped>
.gmap-wrap {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.gmap-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.gt-left, .gt-right { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.plan-name-chip {
  font-size: 12px; font-weight: 600; color: #15803d;
  background: #f0fdf4; border: 1px solid #bbf7d0; padding: 3px 10px; border-radius: 999px;
}
.legend-bar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; font-size: 12px; color: var(--el-text-color-regular); }
.lg-item { display: inline-flex; align-items: center; gap: 4px; }
.lg-dot { width: 9px; height: 9px; border-radius: 50%; display: inline-block; }

.pinning-banner {
  display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap;
  padding: 8px 12px; border-radius: 8px; background: #ecfdf5; border: 1px solid #10b981;
  font-size: 13px; color: #065f46;
}

.gmap-body { display: block; }
.gmap-body.with-side {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 268px;
  gap: 12px;
  align-items: stretch;
}
.gmap-stage { min-width: 0; position: relative; }
.gmap-viewport {
  position: relative;
  height: 540px;
  overflow: hidden;
  border-radius: 10px;
  border: 1px solid var(--el-border-color);
  background: #f1f5f9;
  cursor: grab;
  touch-action: none;
  user-select: none;
}
.mode-picker .gmap-viewport { height: 340px; }
.mode-readonly .gmap-viewport { height: 240px; }
.gmap-viewport.clickable { cursor: crosshair; }
.gmap-viewport.dragging { cursor: grabbing; }
.gmap-canvas {
  position: relative;
  line-height: 0;
  transform-origin: 0 0;
  will-change: transform;
}
.gmap-canvas.animated { transition: transform .2s ease-out; }
.gmap-canvas img {
  display: block;
  width: 100%;
  height: auto;
  pointer-events: none;
  user-select: none;
}

/* 苗木地图标记点 */
.plant-pin {
  position: absolute;
  transform: translate(-50%, -50%) scale(var(--pin-scale, 1));
  display: inline-flex;
  align-items: center;
  gap: 4px;
  cursor: pointer;
  z-index: 2;
}
.plant-pin:hover, .plant-pin.active { z-index: 6; }
.pin-bubble {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 2px solid #fff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, .28);
  flex-shrink: 0;
}
.plant-pin.active .pin-bubble {
  transform: scale(1.22);
  box-shadow: 0 0 0 3px rgba(22, 163, 74, .45), 0 3px 10px rgba(0, 0, 0, .35);
}
.plant-pin.alert .pin-bubble {
  box-shadow: 0 0 0 3px rgba(220, 38, 38, .65), 0 2px 8px rgba(0, 0, 0, .3);
}
.pin-label {
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(15, 23, 42, .84);
  color: #fff;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.3;
  white-space: nowrap;
  box-shadow: 0 2px 6px rgba(0, 0, 0, .2);
}
.plant-pin.active .pin-label { background: #15803d; }
.pin-del {
  width: 16px; height: 16px; border-radius: 50%; border: none;
  background: #dc2626; color: #fff; font-size: 11px; line-height: 16px;
  padding: 0; cursor: pointer;
}

/* 地图悬浮苗木详情卡 */
.map-float-card {
  position: absolute;
  left: 12px;
  bottom: 12px;
  z-index: 12;
  width: 310px;
  max-width: calc(100% - 24px);
  padding: 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, .96);
  backdrop-filter: blur(8px);
  border: 1px solid #cbd5e1;
  box-shadow: 0 10px 28px rgba(15, 23, 42, .18);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mfc-close {
  position: absolute; top: 6px; right: 8px; border: none; background: transparent;
  font-size: 18px; color: #64748b; cursor: pointer; line-height: 1;
}
.mfc-top { display: flex; gap: 10px; align-items: center; }
.mfc-img { width: 58px; height: 58px; border-radius: 8px; object-fit: cover; flex-shrink: 0; border: 1px solid #e2e8f0; }
.mfc-emoji {
  width: 58px; height: 58px; border-radius: 8px; background: #ecfdf5;
  display: flex; align-items: center; justify-content: center; font-size: 26px; flex-shrink: 0;
}
.mfc-meta { min-width: 0; flex: 1; }
.mfc-title { display: flex; align-items: center; gap: 6px; font-size: 14px; }
.mfc-code { font-size: 11px; color: #64748b; }
.mfc-sub { font-size: 12px; color: #475569; margin: 2px 0 4px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mfc-tags { display: flex; gap: 4px; flex-wrap: wrap; }
.mfc-std {
  font-size: 12px; color: #334155; background: #f8fafc; padding: 6px 8px; border-radius: 6px;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.mfc-actions { display: flex; gap: 6px; flex-wrap: wrap; }

/* 右侧苗木清单 */
.gmap-side {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-fill-color-blank);
  display: flex;
  flex-direction: column;
  height: 540px;
  overflow: hidden;
}
.gs-head {
  padding: 10px 12px;
  display: flex; align-items: center; justify-content: space-between;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}
.gs-tabs {
  display: grid; grid-template-columns: repeat(3, 1fr);
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.gs-tabs button {
  border: none; background: transparent; padding: 7px 4px; font-size: 12px;
  color: var(--el-text-color-secondary); cursor: pointer;
}
.gs-tabs button.on {
  color: #15803d; font-weight: 700; background: #f0fdf4;
  border-bottom: 2px solid #16a34a;
}
.gs-list { flex: 1; overflow-y: auto; padding: 6px; display: flex; flex-direction: column; gap: 4px; }
.gs-row {
  display: flex; align-items: center; gap: 8px; padding: 7px 8px; border-radius: 8px;
  cursor: pointer; border: 1px solid transparent; transition: all .12s;
}
.gs-row:hover { background: var(--el-fill-color-light); }
.gs-row.active { background: #f0fdf4; border-color: #86efac; }
.gs-row.pinning { background: #ecfdf5; border-color: #10b981; }
.gs-dot { width: 8px; height: 8px; border-radius: 50%; flex-shrink: 0; }
.gs-info { min-width: 0; flex: 1; }
.gs-name { font-size: 13px; font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.gs-loc { font-size: 11px; color: var(--el-text-color-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.gs-ops { display: flex; align-items: center; gap: 4px; flex-shrink: 0; }

.picker-points-bar { display: flex; gap: 6px; flex-wrap: wrap; }

@media (max-width: 900px) {
  .gmap-body.with-side { grid-template-columns: 1fr; }
  .gmap-viewport { height: 380px; }
  .gmap-side { height: 280px; }
}
</style>
