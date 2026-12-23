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
      title="高德地图定位（输入地址实时联想 · 支持搜索或点击地图精准标点）"
      width="880px"
      top="5vh"
      append-to-body
      destroy-on-close
      @opened="initMap"
      @closed="destroyMap"
    >
      <div class="picker-toolbar">
        <el-select v-model="searchCity" size="small" style="width: 100px" @change="onCityChange">
          <el-option label="广州市" value="广州市" />
          <el-option label="佛山市" value="佛山市" />
          <el-option label="东莞市" value="东莞市" />
          <el-option label="深圳市" value="深圳市" />
          <el-option label="全国" value="全国" />
        </el-select>
        <el-autocomplete
          ref="autoRef"
          v-model="searchText"
          size="small"
          clearable
          :debounce="260"
          :trigger-on-focus="false"
          highlight-first-item
          value-key="name"
          placeholder="输入地点关键词自动联想（如：万达广场、白云工业园、花都）"
          style="flex: 1"
          :fetch-suggestions="fetchPlaceSuggestions"
          @select="pickPoi"
          @keyup.enter="searchPlace"
        >
          <template #default="{ item }">
            <div class="ac-item">
              <div class="ac-main">
                <el-icon class="ac-pin"><Location /></el-icon>
                <span class="ac-name">{{ item.name }}</span>
                <span v-if="item.district" class="ac-dist">{{ item.district }}</span>
              </div>
              <div v-if="item.address" class="ac-addr">{{ item.address }}</div>
            </div>
          </template>
          <template #append>
            <el-button :loading="searching" @click="searchPlace">搜索</el-button>
          </template>
        </el-autocomplete>
        <el-button size="small" type="success" plain :loading="locating" @click="doAutoLocate(false)">
          <el-icon><Aim /></el-icon>自动定位
        </el-button>
      </div>

      <div v-if="searchHint" class="search-inline-hint">{{ searchHint }}</div>

      <div v-if="searchResults.length" class="poi-strip">
        <el-tag
          v-for="(p, i) in searchResults"
          :key="`${p.name}-${i}`"
          size="small"
          class="poi-chip"
          :type="activePoiIndex === i ? 'primary' : 'info'"
          :effect="activePoiIndex === i ? 'dark' : 'plain'"
          @click="pickPoi(p, i)"
        >
          {{ p.name }}{{ p.district || p.address ? `（${p.address || p.district}）` : '' }}
        </el-tag>
      </div>

      <el-alert v-if="mapError" :title="mapError" type="warning" :closable="false" show-icon style="margin-bottom: 8px" />
      <div ref="mapEl" class="picker-map" v-loading="mapLoading" />

      <div class="picked-info">
        <div>
          <strong>已选坐标：</strong>
          <span v-if="draft.lng != null && draft.lat != null">{{ draft.lng }}, {{ draft.lat }}</span>
          <span v-else class="muted">请搜索选择地址，或在地图任意位置点击进行精准标点</span>
        </div>
        <div class="picked-addr-row">
          <el-input v-model="draft.address" size="small" placeholder="详细地址（选点后自动解析，可微调）" />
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
import { GUANGZHOU_CENTER, getAmapSearchConfig, loadAMap, locateCurrentPosition, reverseGeocode, searchAddressTips } from '@/utils/amap'

const props = defineProps({
  lng: { type: [Number, String], default: null },
  lat: { type: [Number, String], default: null },
  address: { type: String, default: '' },
  region: { type: String, default: '' }
})
const emit = defineEmits(['update:lng', 'update:lat', 'update:address', 'update:region', 'picked'])

const visible = ref(false)
const mapEl = ref(null)
const autoRef = ref(null)
const mapLoading = ref(false)
const locating = ref(false)
const searching = ref(false)
const mapError = ref('')
const searchCity = ref('广州市')
const searchText = ref('')
const searchHint = ref('')
const searchResults = ref([])
const activePoiIndex = ref(-1)
const draft = reactive({ lng: null, lat: null, address: '', district: '', region: '' })

let amapLib = null
let mapInstance = null
let marker = null
let querySeq = 0

const hasCoords = computed(() => props.lng != null && props.lng !== '' && props.lat != null && props.lat !== '')

function openPicker() {
  draft.lng = hasCoords.value ? Number(props.lng) : null
  draft.lat = hasCoords.value ? Number(props.lat) : null
  draft.address = props.address || ''
  draft.region = props.region || ''
  draft.district = ''
  searchText.value = ''
  searchHint.value = ''
  searchResults.value = []
  activePoiIndex.value = -1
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

async function emptySearchHint(kw) {
  const cfg = await getAmapSearchConfig()
  if (!cfg.hasClientSearch && !cfg.hasWebServiceKey) {
    return '当前未配置高德搜索密钥（外部连接器 AMAP_LBS），地址联想暂不可用；请直接点击或拖动地图任意位置精准标点'
  }
  return `未搜到「${kw}」的匹配地点，可切换「全国」搜索、换更完整的关键词，或直接在地图上点击定位`
}

async function fetchPlaceSuggestions(queryString, cb) {
  const kw = String(queryString || '').trim()
  if (!kw) {
    cb([])
    return
  }
  const seq = ++querySeq
  searchHint.value = ''
  try {
    const list = await searchAddressTips(amapLib, kw, searchCity.value)
    if (seq !== querySeq) return
    searchResults.value = list
    if (!list.length) {
      const cfg = await getAmapSearchConfig()
      if (seq === querySeq && !cfg.hasClientSearch && !cfg.hasWebServiceKey) {
        searchHint.value = '当前未配置高德搜索密钥（外部连接器 AMAP_LBS），地址联想暂不可用；请直接点击或拖动地图任意位置精准标点'
      }
    }
    cb(list)
  } catch {
    if (seq === querySeq) cb([])
  }
}

function onCityChange() {
  if (searchText.value.trim()) {
    searchPlace()
  }
}

async function searchPlace() {
  const kw = searchText.value.trim()
  if (!kw) return
  searching.value = true
  searchHint.value = ''
  try {
    const list = await searchAddressTips(amapLib, kw, searchCity.value)
    searchResults.value = list
    if (list.length) {
      pickPoi(list[0], 0)
    } else {
      activePoiIndex.value = -1
      searchHint.value = await emptySearchHint(kw)
    }
  } finally {
    searching.value = false
  }
}

function pickPoi(p, idx = 0) {
  if (!p || p.lng == null || p.lat == null) return
  activePoiIndex.value = idx
  searchHint.value = ''
  draft.address = p.address && p.address !== p.name ? `${p.name}（${p.address}）` : p.name
  draft.district = p.district || ''
  draft.region = p.district || (searchCity.value === '全国' ? '' : searchCity.value)
  placeMarker(Number(p.lng), Number(p.lat), false)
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
.search-inline-hint { font-size: 12px; color: #b45309; background: #fffbeb; border: 1px solid #fde68a; border-radius: 6px; padding: 6px 10px; margin-bottom: 8px; }
.poi-strip { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.poi-chip { cursor: pointer; max-width: 100%; overflow: hidden; text-overflow: ellipsis; }
.picker-map { width: 100%; height: 420px; border: 1px solid var(--el-border-color); border-radius: 10px; background: #f5f7fa; }
.picked-info { margin-top: 10px; display: flex; flex-direction: column; gap: 6px; font-size: 13px; }
.picked-addr-row { width: 100%; }
.muted { color: var(--el-text-color-placeholder); }
.ac-item { padding: 4px 0; line-height: 1.4; }
.ac-main { display: flex; align-items: center; gap: 5px; }
.ac-pin { color: var(--el-color-primary); flex-shrink: 0; }
.ac-name { font-weight: 600; color: #1e293b; font-size: 13px; }
.ac-dist { font-size: 11px; color: #2563eb; background: #eff6ff; padding: 0 6px; border-radius: 4px; margin-left: auto; flex-shrink: 0; }
.ac-addr { font-size: 11.5px; color: #64748b; padding-left: 19px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
@media (max-width: 767px) {
  .picker-toolbar { flex-direction: column; align-items: stretch; }
  .picker-toolbar > .el-button, .picker-toolbar > .el-select { width: 100% !important; margin-left: 0; }
  .picker-map { height: 42dvh; min-height: 250px; max-height: 340px; }
}
</style>
