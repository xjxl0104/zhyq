<template>
  <div class="loc-picker-inline">
    <div class="loc-summary">
      <el-tag v-if="hasCoords" type="success" size="small" effect="plain">
        已定位 {{ Number(lng).toFixed(5) }}, {{ Number(lat).toFixed(5) }}
      </el-tag>
      <el-tag v-else type="info" size="small" effect="plain">未定位</el-tag>
      <span v-if="address" class="loc-addr" :title="address">{{ address }}</span>
    </div>
    <div class="loc-btns">
      <el-button size="small" type="primary" plain @click="openPicker">
        <el-icon><Location /></el-icon>{{ hasCoords ? '重新定位' : '地图定位' }}
      </el-button>
      <el-button v-if="hasCoords" size="small" link type="danger" @click="clearCoords">清除坐标</el-button>
    </div>

    <el-dialog
      v-model="visible"
      title="高德地图定位（打开自动定位 · 支持搜索或手动点击精准选点）"
      width="880px"
      top="5vh"
      append-to-body
      destroy-on-close
      @opened="initMap"
      @closed="destroyMap"
    >
      <div class="picker-toolbar">
        <el-input
          v-model="searchText"
          size="small"
          clearable
          placeholder="搜索广州市产业园、写字楼或具体地址（回车搜索）"
          style="flex: 1"
          @keyup.enter="searchPlace"
        >
          <template #append>
            <el-button @click="searchPlace">搜索</el-button>
          </template>
        </el-input>
        <el-button size="small" type="success" plain :loading="locating" @click="doAutoLocate">
          <el-icon><Aim /></el-icon>自动定位到当前位置
        </el-button>
      </div>

      <div v-if="searchResults.length" class="poi-strip">
        <el-tag
          v-for="(p, i) in searchResults"
          :key="i"
          size="small"
          class="poi-chip"
          @click="pickPoi(p)"
        >
          {{ p.name }}（{{ p.address || p.district || '广州' }}）
        </el-tag>
      </div>

      <el-alert v-if="mapError" :title="mapError" type="warning" :closable="false" show-icon style="margin-bottom: 8px" />
      <div ref="mapEl" class="picker-map" v-loading="mapLoading" />

      <div class="picked-info">
        <div>
          <strong>已选坐标：</strong>
          <span v-if="draft.lng != null && draft.lat != null">{{ draft.lng }}, {{ draft.lat }}</span>
          <span v-else class="muted">请点击地图任意位置进行精准标点</span>
        </div>
        <div class="picked-addr-row">
          <el-input v-model="draft.address" size="small" placeholder="详细地址（点击地图后自动解析，可微调）" />
        </div>
      </div>

      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" :disabled="draft.lng == null || draft.lat == null" @click="confirmPick">
          确认此定位
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Aim, Location } from '@element-plus/icons-vue'
import { GUANGZHOU_CENTER, loadAMap, locateCurrentPosition, reverseGeocode } from '@/utils/amap'

const props = defineProps({
  lng: { type: [Number, String], default: null },
  lat: { type: [Number, String], default: null },
  address: { type: String, default: '' },
  region: { type: String, default: '' }
})
const emit = defineEmits(['update:lng', 'update:lat', 'update:address', 'update:region', 'picked'])

const visible = ref(false)
const mapEl = ref(null)
const mapLoading = ref(false)
const locating = ref(false)
const mapError = ref('')
const searchText = ref('')
const searchResults = ref([])
const draft = reactive({ lng: null, lat: null, address: '', district: '', region: '' })

let amapLib = null
let mapInstance = null
let marker = null

const hasCoords = computed(() => props.lng != null && props.lng !== '' && props.lat != null && props.lat !== '')

function openPicker() {
  draft.lng = hasCoords.value ? Number(props.lng) : null
  draft.lat = hasCoords.value ? Number(props.lat) : null
  draft.address = props.address || ''
  draft.region = props.region || ''
  draft.district = ''
  searchText.value = ''
  searchResults.value = []
  mapError.value = ''
  visible.value = true
}

function clearCoords() {
  emit('update:lng', null)
  emit('update:lat', null)
}

async function initMap() {
  mapLoading.value = true
  mapError.value = ''
  try {
    amapLib = await loadAMap()
    if (!mapEl.value) return
    const center = draft.lng != null && draft.lat != null ? [draft.lng, draft.lat] : GUANGZHOU_CENTER
    mapInstance = new amapLib.Map(mapEl.value, {
      zoom: draft.lng != null ? 15 : 11,
      center,
      viewMode: '2D'
    })
    if (amapLib.Scale) mapInstance.addControl(new amapLib.Scale())
    if (amapLib.ToolBar) mapInstance.addControl(new amapLib.ToolBar())

    if (draft.lng != null && draft.lat != null) {
      placeMarker(draft.lng, draft.lat, false)
    }

    mapInstance.on('click', async (e) => {
      const lng = +e.lnglat.getLng().toFixed(6)
      const lat = +e.lnglat.getLat().toFixed(6)
      await placeMarker(lng, lat, true)
    })

    // 若尚未定位，打开即自动定位
    if (draft.lng == null || draft.lat == null) {
      doAutoLocate(true)
    }
  } catch (err) {
    mapError.value = err?.message || '高德地图加载失败'
  } finally {
    mapLoading.value = false
  }
}

async function placeMarker(lng, lat, resolveAddr = true) {
  draft.lng = lng
  draft.lat = lat
  if (!mapInstance || !amapLib) return
  if (!marker) {
    marker = new amapLib.Marker({ position: [lng, lat], draggable: true })
    marker.on('dragend', async (ev) => {
      const p = ev.lnglat
      await placeMarker(+p.getLng().toFixed(6), +p.getLat().toFixed(6), true)
    })
    mapInstance.add(marker)
  } else {
    marker.setPosition([lng, lat])
  }
  mapInstance.setCenter([lng, lat])
  if (resolveAddr) {
    const info = await reverseGeocode(amapLib, lng, lat)
    if (info.address) draft.address = info.address
    if (info.district) draft.district = info.district
    if (info.region) draft.region = info.region
  }
}

async function doAutoLocate(silent = false) {
  locating.value = true
  try {
    const pos = await locateCurrentPosition(amapLib)
    await placeMarker(pos.lng, pos.lat, !pos.address)
    if (pos.address) draft.address = pos.address
    if (pos.district) draft.district = pos.district
    if (pos.region) draft.region = pos.region
    if (mapInstance) mapInstance.setZoom(15)
    if (!silent) ElMessage.success('已自动定位到当前位置，可点击地图微调')
  } catch (e) {
    if (!silent) ElMessage.warning(e?.message || '自动定位失败，请在地图上手动点击定位')
  } finally {
    locating.value = false
  }
}

function searchPlace() {
  const kw = searchText.value.trim()
  if (!kw || !amapLib?.PlaceSearch) return
  const ps = new amapLib.PlaceSearch({ city: '广州市', citylimit: false, pageSize: 6 })
  ps.search(kw, (status, res) => {
    if (status === 'complete' && res?.poiList?.pois?.length) {
      searchResults.value = res.poiList.pois.map((p) => ({
        name: p.name,
        address: p.address || '',
        district: p.adname || '',
        lng: +p.location.lng.toFixed(6),
        lat: +p.location.lat.toFixed(6)
      }))
      pickPoi(searchResults.value[0])
    } else {
      searchResults.value = []
      ElMessage.info('未搜到匹配地点，请换关键词或在地图上直接点击定位')
    }
  })
}

function pickPoi(p) {
  draft.address = p.address ? `${p.name}（${p.address}）` : p.name
  draft.district = p.district || ''
  draft.region = p.district ? `广州市${p.district}` : '广州市'
  placeMarker(p.lng, p.lat, false)
  if (mapInstance) mapInstance.setZoom(16)
}

function confirmPick() {
  emit('update:lng', draft.lng)
  emit('update:lat', draft.lat)
  if (draft.address) emit('update:address', draft.address)
  if (draft.region) emit('update:region', draft.region)
  emit('picked', { ...draft })
  visible.value = false
}

function destroyMap() {
  if (mapInstance) {
    try { mapInstance.destroy() } catch { /* ignore */ }
    mapInstance = null
    marker = null
  }
}
</script>

<style scoped>
.loc-picker-inline { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; width: 100%; }
.loc-summary { display: flex; align-items: center; gap: 8px; flex: 1; min-width: 0; }
.loc-addr { font-size: 12px; color: var(--el-text-color-secondary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.loc-btns { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.picker-toolbar { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; flex-wrap: wrap; }
.poi-strip { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.poi-chip { cursor: pointer; max-width: 100%; overflow: hidden; text-overflow: ellipsis; }
.picker-map { width: 100%; height: 420px; border: 1px solid var(--el-border-color); border-radius: 10px; background: #f5f7fa; }
.picked-info { margin-top: 10px; display: flex; flex-direction: column; gap: 6px; font-size: 13px; }
.picked-addr-row { width: 100%; }
.muted { color: var(--el-text-color-placeholder); }
@media (max-width: 767px) {
  .picker-toolbar { flex-direction: column; align-items: stretch; }
  .picker-toolbar > .el-button { width: 100%; margin-left: 0; }
  .picker-map { height: 42dvh; min-height: 250px; max-height: 340px; }
}
</style>
