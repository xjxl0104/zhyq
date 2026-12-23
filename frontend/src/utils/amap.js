import request from '@/utils/request'

// 高德地图 JS API v2.0 懒加载器（广州市招商地图与渠道/客户/线索定位共用）
export const AMAP_KEY = '8058f4d480f1f1fbdb2c8122047e4bdb'
export const GUANGZHOU_CENTER = [113.264434, 23.129162]
export const GUANGZHOU_DISTRICTS = [
  '天河区', '白云区', '花都区', '黄埔区', '番禺区',
  '南沙区', '增城区', '从化区', '海珠区', '荔湾区', '越秀区'
]

let loaderPromise = null
let jsConfigCache = null

async function fetchAmapJsConfig() {
  if (jsConfigCache) return jsConfigCache
  try {
    jsConfigCache = (await request.get('/crm/geo/js-config', { silent: true })) || {}
  } catch {
    jsConfigCache = {}
  }
  return jsConfigCache
}

export async function getAmapSearchConfig() {
  const cfg = await fetchAmapJsConfig()
  return {
    hasClientSearch: Boolean(cfg?.securityJsCode),
    hasWebServiceKey: Boolean(cfg?.hasWebServiceKey)
  }
}

export async function loadAMap() {
  if (typeof window === 'undefined') return Promise.reject(new Error('非浏览器环境'))
  if (window.AMap) return window.AMap
  if (loaderPromise) return loaderPromise

  const cfg = await fetchAmapJsConfig()
  const effKey = cfg?.webJsKey || AMAP_KEY
  if (cfg?.securityJsCode) {
    window._AMapSecurityConfig = { securityJsCode: cfg.securityJsCode }
  }

  loaderPromise = new Promise((resolve, reject) => {
    const existing = document.querySelector('script[data-zhyq-amap="1"]')
    if (existing) {
      existing.addEventListener('load', () => resolve(window.AMap))
      existing.addEventListener('error', () => reject(new Error('高德地图脚本加载失败')))
      return
    }
    const script = document.createElement('script')
    script.setAttribute('data-zhyq-amap', '1')
    script.async = true
    script.src = `https://webapi.amap.com/maps?v=2.0&key=${effKey}&plugin=AMap.AutoComplete,AMap.Geolocation,AMap.Geocoder,AMap.PlaceSearch,AMap.Scale,AMap.ToolBar`
    script.onload = () => {
      if (window.AMap) resolve(window.AMap)
      else {
        loaderPromise = null
        reject(new Error('高德地图初始化失败，请检查网络或 Key 配置'))
      }
    }
    script.onerror = () => {
      loaderPromise = null
      reject(new Error('高德地图加载失败，请检查网络连接'))
    }
    document.head.appendChild(script)
  })
  return loaderPromise
}

/**
 * 实时地址输入联想：
 * 1) 先尝试高德客户端 AutoComplete / PlaceSearch（若已配置 securityJsCode 时毫秒级响应）；
 * 2) 若客户端无结果或被高德安全密钥拦截，自动调用后端 /crm/geo/tips（高德 Web 服务 -> 开放地理编码 + GCJ-02 纠偏）。
 */
export async function searchAddressTips(AMap, keyword, city = '广州市') {
  const kw = String(keyword || '').trim()
  if (!kw) return []

  const clientTips = await searchClientAutoComplete(AMap, kw, city)
  if (clientTips.length) return clientTips

  try {
    const serverTips = await request.get('/crm/geo/tips', {
      params: { keyword: kw, city: city || '广州市' },
      timeout: 5000,
      silent: true
    })
    if (Array.isArray(serverTips) && serverTips.length) {
      return serverTips
    }
  } catch {
    // 忽略后端网络异常，继续兜底
  }
  return []
}

function searchClientAutoComplete(AMap, kw, city) {
  return new Promise((resolve) => {
    if (!AMap) {
      resolve([])
      return
    }
    let settled = false
    const done = (rows) => {
      if (settled) return
      settled = true
      resolve(rows || [])
    }
    // 1.5s 超时防客户端插件无响应卡住联想框
    const timer = setTimeout(() => done([]), 1500)

    const tryPlaceSearch = () => {
      if (!AMap.PlaceSearch) {
        clearTimeout(timer)
        done([])
        return
      }
      try {
        const ps = new AMap.PlaceSearch({ city: city === '全国' ? '' : city, citylimit: false, pageSize: 8 })
        ps.search(kw, (status, res) => {
          clearTimeout(timer)
          if (status === 'complete' && res?.poiList?.pois?.length) {
            done(res.poiList.pois.filter((p) => p?.location).map((p) => ({
              name: p.name,
              address: p.address || '',
              district: `${p.cityname || ''}${p.adname || ''}`.trim() || p.adname || '',
              lng: +p.location.lng.toFixed(6),
              lat: +p.location.lat.toFixed(6),
              source: 'AMAP_JS'
            })))
          } else {
            done([])
          }
        })
      } catch {
        clearTimeout(timer)
        done([])
      }
    }

    if (AMap.AutoComplete) {
      try {
        const ac = new AMap.AutoComplete({ city: city === '全国' ? '全国' : city, citylimit: false })
        ac.search(kw, (status, res) => {
          if (status === 'complete' && res?.tips?.length) {
            const valid = res.tips
              .filter((t) => t?.location && (t.location.lng != null || typeof t.location.getLng === 'function'))
              .slice(0, 8)
              .map((t) => ({
                name: t.name,
                address: typeof t.address === 'string' ? t.address : '',
                district: t.district || '',
                lng: +(t.location.lng ?? t.location.getLng()).toFixed(6),
                lat: +(t.location.lat ?? t.location.getLat()).toFixed(6),
                source: 'AMAP_JS'
              }))
            if (valid.length) {
              clearTimeout(timer)
              done(valid)
              return
            }
          }
          tryPlaceSearch()
        })
      } catch {
        tryPlaceSearch()
      }
    } else {
      tryPlaceSearch()
    }
  })
}

/** 逆地理编码：坐标 -> { address, district, region }，客户端失败时自动走后端 /crm/geo/regeo */
export async function reverseGeocode(AMap, lng, lat) {
  const clientRes = await new Promise((resolve) => {
    if (!AMap || !AMap.Geocoder) {
      resolve(null)
      return
    }
    let doneFlag = false
    const finish = (v) => {
      if (doneFlag) return
      doneFlag = true
      resolve(v)
    }
    const timer = setTimeout(() => finish(null), 1500)
    try {
      const geocoder = new AMap.Geocoder({ city: '广州市', radius: 500 })
      geocoder.getAddress([lng, lat], (status, result) => {
        clearTimeout(timer)
        if (status === 'complete' && result?.regeocode?.formattedAddress) {
          const comp = result.regeocode.addressComponent || {}
          const district = comp.district || ''
          const city = comp.city || comp.province || '广州市'
          finish({
            address: result.regeocode.formattedAddress || '',
            district,
            region: `${city}${district}`
          })
        } else {
          finish(null)
        }
      })
    } catch {
      clearTimeout(timer)
      finish(null)
    }
  })
  if (clientRes?.address) return clientRes

  try {
    const serverRes = await request.get('/crm/geo/regeo', { params: { lng, lat }, timeout: 4000, silent: true })
    if (serverRes && (serverRes.address || serverRes.region)) {
      return {
        address: serverRes.address || '',
        district: serverRes.district || '',
        region: serverRes.region || ''
      }
    }
  } catch {
    // ignore
  }
  return { address: '', district: '', region: '' }
}

/** 自动定位：优先高德 Geolocation，失败时回退浏览器原生定位 */
export function locateCurrentPosition(AMap) {
  return new Promise((resolve, reject) => {
    const fallbackNative = () => {
      if (!navigator.geolocation) {
        reject(new Error('当前设备不支持自动定位，请在地图上手动点击选点'))
        return
      }
      navigator.geolocation.getCurrentPosition(
        (pos) => resolve({ lng: +pos.coords.longitude.toFixed(6), lat: +pos.coords.latitude.toFixed(6), address: '', district: '' }),
        () => reject(new Error('未获取到定位权限，请在地图上手动点击精准定位')),
        { enableHighAccuracy: true, timeout: 8000 }
      )
    }

    if (AMap && AMap.Geolocation) {
      try {
        const geo = new AMap.Geolocation({
          enableHighAccuracy: true,
          timeout: 8000,
          convert: true
        })
        geo.getCurrentPosition((status, result) => {
          if (status === 'complete' && result?.position) {
            const lng = +(result.position.lng ?? result.position.getLng?.()).toFixed(6)
            const lat = +(result.position.lat ?? result.position.getLat?.()).toFixed(6)
            const comp = result.addressComponent || {}
            resolve({
              lng,
              lat,
              address: result.formattedAddress || '',
              district: comp.district || '',
              region: `${comp.city || comp.province || '广州市'}${comp.district || ''}`
            })
          } else {
            fallbackNative()
          }
        })
      } catch {
        fallbackNative()
      }
    } else {
      fallbackNative()
    }
  })
}
