// 高德地图 JS API v2.0 懒加载器（广州市招商地图与渠道/客户/线索定位共用）
export const AMAP_KEY = '8058f4d480f1f1fbdb2c8122047e4bdb'
export const GUANGZHOU_CENTER = [113.264434, 23.129162]
export const GUANGZHOU_DISTRICTS = [
  '天河区', '白云区', '花都区', '黄埔区', '番禺区',
  '南沙区', '增城区', '从化区', '海珠区', '荔湾区', '越秀区'
]

let loaderPromise = null

export function loadAMap() {
  if (typeof window === 'undefined') return Promise.reject(new Error('非浏览器环境'))
  if (window.AMap) return Promise.resolve(window.AMap)
  if (loaderPromise) return loaderPromise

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
    script.src = `https://webapi.amap.com/maps?v=2.0&key=${AMAP_KEY}&plugin=AMap.Geolocation,AMap.Geocoder,AMap.PlaceSearch,AMap.Scale,AMap.ToolBar`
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

/** 逆地理编码：坐标 -> { address, district, region } */
export function reverseGeocode(AMap, lng, lat) {
  return new Promise((resolve) => {
    if (!AMap || !AMap.Geocoder) {
      resolve({ address: '', district: '', region: '' })
      return
    }
    try {
      const geocoder = new AMap.Geocoder({ city: '广州市', radius: 500 })
      geocoder.getAddress([lng, lat], (status, result) => {
        if (status === 'complete' && result?.regeocode) {
          const comp = result.regeocode.addressComponent || {}
          const district = comp.district || ''
          const city = comp.city || comp.province || '广州市'
          resolve({
            address: result.regeocode.formattedAddress || '',
            district,
            region: `${city}${district}`
          })
        } else {
          resolve({ address: '', district: '', region: '' })
        }
      })
    } catch {
      resolve({ address: '', district: '', region: '' })
    }
  })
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
