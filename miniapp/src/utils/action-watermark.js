// 现场水印照：在照片底部叠加时间、经纬度、提交人与客户。合成失败时抛出错误，不使用未加水印的原片。
function getImageInfo(src) {
  return new Promise((resolve, reject) => {
    uni.getImageInfo({
      src,
      success: resolve,
      fail: () => reject(new Error('照片读取失败，请重新拍摄'))
    })
  })
}

function writeOffscreenCanvasToTempFile(canvas) {
  return new Promise((resolve, reject) => {
    if (typeof canvas?.toDataURL !== 'function') return reject(new Error('no_toDataURL'))
    const getFs = (typeof uni !== 'undefined' && typeof uni.getFileSystemManager === 'function')
      ? () => uni.getFileSystemManager()
      : (typeof wx !== 'undefined' && typeof wx.getFileSystemManager === 'function' ? () => wx.getFileSystemManager() : null)
    const userDataPath = (typeof wx !== 'undefined' && wx.env && wx.env.USER_DATA_PATH) || ''
    if (!getFs || !userDataPath) return reject(new Error('no_fs'))
    let dataUrl = ''
    try {
      dataUrl = canvas.toDataURL('image/jpeg', 0.85)
    } catch (e) {
      return reject(e)
    }
    const base64 = String(dataUrl || '').replace(/^data:image\/[^;]+;base64,/, '')
    if (!base64) return reject(new Error('empty_data_url'))
    const filePath = `${userDataPath}/wm_${Date.now()}_${Math.random().toString(36).slice(2, 8)}.jpg`
    getFs().writeFile({
      filePath,
      data: base64,
      encoding: 'base64',
      success: () => resolve(filePath),
      fail: reject
    })
  })
}

export async function watermarkPhoto(src, text) {
  const info = await getImageInfo(src)
  const longest = Math.max(info.width, info.height)
  const scale = Math.min(1, 1080 / longest)
  const width = Math.round(info.width * scale)
  const height = Math.round(info.height * scale)
  const canvas = uni.createOffscreenCanvas({ type: '2d', width, height })
  const context = canvas.getContext('2d')
  const image = canvas.createImage()
  await new Promise((resolve, reject) => {
    image.onload = resolve
    image.onerror = () => reject(new Error('照片读取失败，请重新拍摄'))
    image.src = src
  })
  context.drawImage(image, 0, 0, width, height)

  const fontSize = Math.max(16, Math.round(width / 28))
  const lines = String(text).split('\n')
  const lineHeight = Math.round(fontSize * 1.45)
  const blockHeight = lineHeight * lines.length + Math.round(fontSize * 0.7)
  context.fillStyle = 'rgba(0, 0, 0, 0.55)'
  context.fillRect(0, height - blockHeight, width, blockHeight)
  context.fillStyle = '#ffffff'
  context.font = `${fontSize}px sans-serif`
  context.textBaseline = 'middle'
  lines.forEach((line, index) => {
    context.fillText(line, Math.round(fontSize * 0.6), height - blockHeight + Math.round(lineHeight * (index + 0.7)))
  })

  try {
    return await writeOffscreenCanvasToTempFile(canvas)
  } catch (_) {
    // 兜底：部分环境支持离屏 canvasToTempFilePath
  }

  const output = await new Promise((resolve, reject) => {
    uni.canvasToTempFilePath({
      canvas,
      fileType: 'jpg',
      quality: 0.85,
      success: result => resolve(result.tempFilePath),
      fail: () => reject(new Error('水印照片生成失败，请重新拍摄'))
    })
  })
  return output
}
