import html2canvas from 'html2canvas'

function esc(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function statusText(st) {
  if (st === 'COMPLETED') return '已自动完成'
  if (st === 'OVERDUE') return '已逾期未完成'
  if (st === 'IN_PROGRESS') return '巡检中'
  return '待巡检'
}

/**
 * 构建专为图片输出设计的 1080px 宽高清巡检报告 HTML 结构：
 * - 顶部深蓝质感抬头 + 基础元数据卡片 + 5 格 KPI 汇总
 * - 异常问题汇总表（如有）
 * - 分班次独立卡片：每个检查项采用「上方信息栏 + 下方超大高清现场照片网格（单图 520px 宽 / 多图双列 485px 宽，完整保留原始比例与水印）」
 * - 底部签字栏与页脚说明
 */
export function buildReportImageHtml(detail, photoDataUrls = {}) {
  const d = detail || {}
  const s = d.snapshot || {}
  const tpl = s.template || {}
  const sum = s.summary || {}
  const issues = Array.isArray(s.issues) ? s.issues : []
  const tasks = Array.isArray(s.tasks) ? s.tasks : []
  const showIssues = tpl.includeIssues !== false && issues.length > 0
  const showPhotos = tpl.includePhotos !== false
  const showSummary = tpl.includeSummary !== false
  const signRoles = Array.isArray(tpl.signRoles) && tpl.signRoles.length
    ? tpl.signRoles
    : ['巡检人', '复核人', '物业负责人']

  const summaryHtml = showSummary
    ? `<div class="ri-kpi-grid">
        <div class="ri-kpi">
          <div class="ri-kpi-label">纳入班次数</div>
          <div class="ri-kpi-val">${esc(sum.taskCount ?? tasks.length)}</div>
        </div>
        <div class="ri-kpi ok">
          <div class="ri-kpi-label">已完成班次</div>
          <div class="ri-kpi-val">${esc(sum.completedCount ?? 0)}</div>
        </div>
        <div class="ri-kpi primary">
          <div class="ri-kpi-label">班次完成率</div>
          <div class="ri-kpi-val">${esc(sum.completionRate ?? 0)}%</div>
        </div>
        <div class="ri-kpi">
          <div class="ri-kpi-label">检查项完成</div>
          <div class="ri-kpi-val">${esc(sum.checkedItems ?? 0)} / ${esc(sum.totalItems ?? 0)}</div>
        </div>
        <div class="ri-kpi ${(sum.issueCount ?? 0) > 0 ? 'warn' : ''}">
          <div class="ri-kpi-label">发现异常项</div>
          <div class="ri-kpi-val">${esc(sum.issueCount ?? 0)}</div>
        </div>
      </div>`
    : ''

  const issuesHtml = showIssues
    ? `<div class="ri-section">
        <div class="ri-sec-title"><span class="ri-sec-bar warn"></span>一、巡检异常问题汇总（共 ${issues.length} 项）</div>
        <table class="ri-table">
          <thead>
            <tr>
              <th style="width:92px">班次</th>
              <th style="width:155px">巡检任务</th>
              <th style="width:165px">异常检查项</th>
              <th style="width:108px">异常分类</th>
              <th>问题描述</th>
              <th style="width:92px">巡检人</th>
              <th style="width:128px">关联工单</th>
            </tr>
          </thead>
          <tbody>
            ${issues.map((i) => `<tr>
              <td>${esc(i.slotLabel || '-')}</td>
              <td>${esc(i.templateName || '-')}</td>
              <td><b>${esc(i.itemName || '-')}</b></td>
              <td><span class="ri-pill danger">${esc(i.issueCategory || '异常')}</span></td>
              <td style="color:#b91c1c">${esc(i.issueDesc || '-')}</td>
              <td>${esc(i.inspectorName || '-')}</td>
              <td>${esc(i.workOrderCode || '-')}</td>
            </tr>`).join('')}
          </tbody>
        </table>
      </div>`
    : ''

  const tasksHtml = tasks.map((t, idx) => {
    const isDone = t.status === 'COMPLETED'
    const items = Array.isArray(t.items) ? t.items : []
    const itemsHtml = items.map((it) => {
      const photos = showPhotos
        ? (it.photos || []).filter((p) => p?.fileId && photoDataUrls[p.fileId])
        : []
      const resBadge = !it.checked
        ? '<span class="ri-pill muted">未打卡</span>'
        : (it.result === 'ABNORMAL'
          ? '<span class="ri-pill danger">发现异常</span>'
          : '<span class="ri-pill ok">检查正常</span>')
      const cardCls = !it.checked
        ? 'ri-item-card unchecked'
        : (it.result === 'ABNORMAL' ? 'ri-item-card abnormal' : 'ri-item-card')

      const issueLine = it.result === 'ABNORMAL'
        ? `<div class="ri-item-issue"><b>异常说明：</b>[${esc(it.issueCategory || '异常')}] ${esc(it.issueDesc || '-')}</div>`
        : ''

      const gridCls = photos.length === 1 ? 'ri-photo-grid single' : 'ri-photo-grid multi'
      const photosHtml = photos.length
        ? `<div class="${gridCls}">
            ${photos.map((p, pi) => `<div class="ri-photo-box">
              <img src="${photoDataUrls[p.fileId]}" class="ri-photo-img" alt="现场水印照片${pi + 1}" />
              <div class="ri-photo-cap">现场照片 ${photos.length > 1 ? `#${pi + 1} ` : ''}· 打卡人：${esc(it.capturedBy || '-')} · ${esc(it.capturedTime || '-')}</div>
            </div>`).join('')}
          </div>`
        : (showPhotos && it.checked
          ? '<div class="ri-no-photo">（本项无现场水印照片附件）</div>'
          : '')

      return `<div class="${cardCls}">
        <div class="ri-item-head">
          <div class="ri-item-left">
            <span class="ri-seq">${esc(it.seqNo ?? '')}</span>
            <span class="ri-item-name">${esc(it.itemName || '-')}</span>
            ${it.areaPoint ? `<span class="ri-point">${esc(it.areaPoint)}</span>` : ''}
          </div>
          <div class="ri-item-right">
            ${resBadge}
            <span class="ri-item-time">${it.checked ? `${esc(it.capturedBy || '-')} · ${esc(it.capturedTime || '')}` : '尚未现场拍照打卡'}</span>
          </div>
        </div>
        ${issueLine}
        ${photosHtml}
      </div>`
    }).join('')

    return `<div class="ri-task-card">
      <div class="ri-task-head">
        <div class="ri-task-title-wrap">
          <span class="ri-task-idx">班次 ${idx + 1}</span>
          <span class="ri-task-title">[${esc(t.slotLabel || '-')}] ${esc(t.templateName || '-')}</span>
        </div>
        <span class="ri-task-status ${isDone ? 'done' : 'pending'}">${esc(statusText(t.status))}（${esc(t.completedItems ?? 0)}/${esc(t.totalItems ?? 0)} 项）</span>
      </div>
      <div class="ri-task-meta">
        <span><b>巡检区域：</b>${esc(t.area || '-')}</span>
        <span><b>巡检人：</b>${esc(t.inspectorName || '未指派')}</span>
        ${t.deadlineTime ? `<span><b>截止时间：</b>${esc(t.deadlineTime)}</span>` : ''}
      </div>
      <div class="ri-items-wrap">${itemsHtml || '<div class="ri-no-photo">暂无检查项明细</div>'}</div>
    </div>`
  }).join('')

  const signsHtml = signRoles.map((role) => `
    <div class="ri-sign-item">
      <span class="ri-sign-label">${esc(role)}签字：</span>
      <span class="ri-sign-line"></span>
    </div>
  `).join('')

  return `
    <div class="ri-root">
      <style>
        .ri-root {
          width: 1080px;
          box-sizing: border-box;
          background: #ffffff;
          color: #0f172a;
          font-family: "Microsoft YaHei", "PingFang SC", "Hiragino Sans GB", "Helvetica Neue", Arial, sans-serif;
          padding: 32px 36px 36px;
          line-height: 1.55;
        }
        .ri-root * { box-sizing: border-box; }
        .ri-banner {
          background: linear-gradient(135deg, #1e3a8a 0%, #2563eb 60%, #3b82f6 100%);
          color: #ffffff;
          border-radius: 14px;
          padding: 24px 28px 22px;
          margin-bottom: 18px;
          text-align: center;
          position: relative;
        }
        .ri-org {
          font-size: 14px;
          letter-spacing: 2px;
          color: rgba(255, 255, 255, 0.88);
          margin-bottom: 6px;
        }
        .ri-title {
          font-size: 28px;
          font-weight: 700;
          margin: 0;
          letter-spacing: 1px;
        }
        .ri-no-badge {
          display: inline-block;
          margin-top: 10px;
          padding: 4px 14px;
          border-radius: 999px;
          background: rgba(255, 255, 255, 0.16);
          border: 1px solid rgba(255, 255, 255, 0.28);
          font-size: 13px;
          font-family: Consolas, Menlo, monospace;
        }
        .ri-meta-box {
          display: grid;
          grid-template-columns: repeat(3, 1fr);
          gap: 10px 18px;
          padding: 14px 18px;
          border-radius: 10px;
          background: #f8fafc;
          border: 1px solid #e2e8f0;
          font-size: 14px;
          margin-bottom: 18px;
        }
        .ri-meta-box span { color: #64748b; }
        .ri-meta-box b { color: #0f172a; font-weight: 600; }
        .ri-remark {
          grid-column: 1 / -1;
          padding-top: 8px;
          border-top: 1px dashed #cbd5e1;
          color: #334155;
        }
        .ri-kpi-grid {
          display: grid;
          grid-template-columns: repeat(5, 1fr);
          gap: 12px;
          margin-bottom: 22px;
        }
        .ri-kpi {
          border-radius: 10px;
          border: 1px solid #e2e8f0;
          background: #f8fafc;
          padding: 14px 12px;
          text-align: center;
        }
        .ri-kpi-label { font-size: 13px; color: #64748b; margin-bottom: 4px; }
        .ri-kpi-val { font-size: 24px; font-weight: 700; color: #0f172a; }
        .ri-kpi.ok { background: #f0fdf4; border-color: #bbf7d0; }
        .ri-kpi.ok .ri-kpi-val { color: #15803d; }
        .ri-kpi.primary { background: #eff6ff; border-color: #bfdbfe; }
        .ri-kpi.primary .ri-kpi-val { color: #1d4ed8; }
        .ri-kpi.warn { background: #fef2f2; border-color: #fecaca; }
        .ri-kpi.warn .ri-kpi-val { color: #dc2626; }
        .ri-section { margin-bottom: 22px; }
        .ri-sec-title {
          display: flex;
          align-items: center;
          gap: 10px;
          font-size: 18px;
          font-weight: 700;
          color: #0f172a;
          margin-bottom: 12px;
        }
        .ri-sec-bar {
          display: inline-block;
          width: 5px;
          height: 20px;
          border-radius: 3px;
          background: #2563eb;
        }
        .ri-sec-bar.warn { background: #dc2626; }
        .ri-table {
          width: 100%;
          border-collapse: collapse;
          font-size: 13px;
        }
        .ri-table th, .ri-table td {
          border: 1px solid #cbd5e1;
          padding: 9px 10px;
          text-align: left;
          vertical-align: top;
        }
        .ri-table th {
          background: #f1f5f9;
          color: #334155;
          font-weight: 600;
        }
        .ri-task-card {
          border: 1px solid #cbd5e1;
          border-radius: 12px;
          overflow: hidden;
          margin-bottom: 20px;
          background: #ffffff;
        }
        .ri-task-head {
          display: flex;
          justify-content: space-between;
          align-items: center;
          gap: 12px;
          padding: 12px 18px;
          background: #eff6ff;
          border-bottom: 1px solid #bfdbfe;
        }
        .ri-task-title-wrap { display: flex; align-items: center; gap: 10px; }
        .ri-task-idx {
          display: inline-block;
          padding: 3px 10px;
          border-radius: 6px;
          background: #2563eb;
          color: #fff;
          font-size: 13px;
          font-weight: 700;
        }
        .ri-task-title { font-size: 16px; font-weight: 700; color: #0f172a; }
        .ri-task-status {
          padding: 4px 12px;
          border-radius: 999px;
          font-size: 13px;
          font-weight: 600;
          white-space: nowrap;
        }
        .ri-task-status.done { background: #16a34a; color: #ffffff; }
        .ri-task-status.pending { background: #dc2626; color: #ffffff; }
        .ri-task-meta {
          display: flex;
          flex-wrap: wrap;
          gap: 10px 26px;
          padding: 10px 18px;
          background: #f8fafc;
          border-bottom: 1px solid #e2e8f0;
          font-size: 13.5px;
          color: #334155;
        }
        .ri-items-wrap {
          padding: 14px 16px 16px;
          display: flex;
          flex-direction: column;
          gap: 14px;
        }
        .ri-item-card {
          border: 1px solid #e2e8f0;
          border-radius: 10px;
          padding: 14px 16px;
          background: #ffffff;
        }
        .ri-item-card.abnormal {
          border-color: #fca5a5;
          background: #fff5f5;
        }
        .ri-item-card.unchecked {
          border-color: #fde68a;
          background: #fffbeb;
        }
        .ri-item-head {
          display: flex;
          justify-content: space-between;
          align-items: center;
          gap: 12px;
          flex-wrap: wrap;
        }
        .ri-item-left {
          display: flex;
          align-items: center;
          gap: 8px;
          flex-wrap: wrap;
        }
        .ri-seq {
          display: inline-flex;
          align-items: center;
          justify-content: center;
          width: 24px;
          height: 24px;
          border-radius: 50%;
          background: #2563eb;
          color: #ffffff;
          font-size: 13px;
          font-weight: 700;
          flex-shrink: 0;
        }
        .ri-item-name { font-size: 15px; font-weight: 700; color: #0f172a; }
        .ri-point {
          padding: 2px 8px;
          border-radius: 4px;
          background: #f1f5f9;
          border: 1px solid #cbd5e1;
          font-size: 12px;
          color: #475569;
        }
        .ri-item-right {
          display: flex;
          align-items: center;
          gap: 10px;
          flex-wrap: wrap;
        }
        .ri-item-time { font-size: 13px; color: #64748b; }
        .ri-pill {
          display: inline-block;
          padding: 2px 10px;
          border-radius: 999px;
          font-size: 12.5px;
          font-weight: 600;
        }
        .ri-pill.ok { background: #dcfce7; color: #15803d; }
        .ri-pill.danger { background: #fee2e2; color: #dc2626; }
        .ri-pill.muted { background: #e2e8f0; color: #475569; }
        .ri-item-issue {
          margin-top: 10px;
          padding: 8px 12px;
          border-radius: 6px;
          background: #fee2e2;
          color: #991b1b;
          font-size: 13.5px;
        }
        .ri-photo-grid {
          margin-top: 12px;
          display: grid;
          gap: 14px;
        }
        .ri-photo-grid.single {
          grid-template-columns: minmax(0, 560px);
        }
        .ri-photo-grid.multi {
          grid-template-columns: repeat(2, minmax(0, 1fr));
        }
        .ri-photo-box {
          border: 1px solid #cbd5e1;
          border-radius: 8px;
          overflow: hidden;
          background: #0f172a;
          display: flex;
          flex-direction: column;
        }
        .ri-photo-img {
          display: block;
          width: 100%;
          height: auto;
          max-height: 460px;
          object-fit: contain;
          background: #0f172a;
        }
        .ri-photo-cap {
          padding: 6px 10px;
          background: #f8fafc;
          border-top: 1px solid #e2e8f0;
          font-size: 12px;
          color: #475569;
        }
        .ri-no-photo {
          margin-top: 8px;
          font-size: 12.5px;
          color: #94a3b8;
        }
        .ri-sign-row {
          display: flex;
          justify-content: space-between;
          flex-wrap: wrap;
          gap: 18px;
          margin-top: 26px;
          padding-top: 18px;
          border-top: 2px dashed #cbd5e1;
          font-size: 15px;
          color: #1e293b;
        }
        .ri-sign-line {
          display: inline-block;
          width: 150px;
          border-bottom: 1.5px solid #334155;
          margin-left: 6px;
        }
        .ri-footer {
          margin-top: 18px;
          text-align: center;
          font-size: 12.5px;
          color: #64748b;
        }
      </style>

      <div class="ri-banner">
        <div class="ri-org">${esc(tpl.orgName || '园区物业服务中心')}</div>
        <h1 class="ri-title">${esc(d.title || '巡检报告')}</h1>
        <div class="ri-no-badge">报告编号：${esc(d.reportNo || '-')}</div>
      </div>

      <div class="ri-meta-box">
        <div><span>归属日期：</span><b>${esc(d.reportDate || '-')}</b></div>
        <div><span>所属项目：</span><b>${esc(tpl.projectName || '-')}</b></div>
        <div><span>报告模板：</span><b>${esc(d.templateName || '-')}</b></div>
        <div><span>生成人：</span><b>${esc(d.creatorName || '-')}</b></div>
        <div><span>生成时间：</span><b>${esc(s.generatedAt || d.createTime || '-')}</b></div>
        <div><span>纳入班次：</span><b>${esc(tasks.length)} 个班次</b></div>
        ${d.remark ? `<div class="ri-remark"><span>备注说明：</span>${esc(d.remark)}</div>` : ''}
      </div>

      ${summaryHtml}
      ${issuesHtml}

      <div class="ri-section">
        <div class="ri-sec-title">
          <span class="ri-sec-bar"></span>
          ${showIssues ? '二' : '一'}、巡检班次与现场水印照片明细
        </div>
        ${tasksHtml}
      </div>

      <div class="ri-sign-row">${signsHtml}</div>
      ${tpl.footerNote ? `<div class="ri-footer">${esc(tpl.footerNote)}</div>` : ''}
    </div>
  `
}

async function waitImagesLoaded(container) {
  const imgs = Array.from(container.querySelectorAll('img'))
  await Promise.all(imgs.map((img) => {
    if (img.complete && img.naturalWidth > 0) return Promise.resolve()
    return new Promise((resolve) => {
      const done = () => resolve()
      img.addEventListener('load', done, { once: true })
      img.addEventListener('error', done, { once: true })
    })
  }))
}

/**
 * 离屏按固定 1080px 宽度渲染整份巡检报告并输出高清 PNG DataURL（自动规避超长画布上限）。
 */
export async function renderReportToPngDataUrl(detail, photoDataUrls = {}) {
  const host = document.createElement('div')
  host.style.position = 'fixed'
  host.style.left = '-12000px'
  host.style.top = '0'
  host.style.width = '1080px'
  host.style.zIndex = '-1'
  host.style.pointerEvents = 'none'
  host.style.background = '#ffffff'
  host.innerHTML = buildReportImageHtml(detail, photoDataUrls)
  document.body.appendChild(host)

  try {
    await waitImagesLoaded(host)
    const target = host.firstElementChild || host
    const contentHeight = Math.max(target.scrollHeight, target.offsetHeight, 600)
    // 浏览器 canvas 单边安全上限取 14000px，普通报告按 2 倍超清输出，极长报告自动平滑缩放防白图
    const maxSafeHeight = 14000
    const scale = contentHeight * 2 <= maxSafeHeight
      ? 2
      : Math.max(1, Math.floor((maxSafeHeight / contentHeight) * 100) / 100)

    const canvas = await html2canvas(target, {
      scale,
      width: 1080,
      windowWidth: 1080,
      backgroundColor: '#ffffff',
      useCORS: true,
      allowTaint: false,
      logging: false
    })
    return {
      dataUrl: canvas.toDataURL('image/png'),
      width: canvas.width,
      height: canvas.height
    }
  } finally {
    if (host.parentNode) host.parentNode.removeChild(host)
  }
}

export function buildReportImageFilename(detail) {
  const date = (detail?.reportDate || 'report').replace(/[^0-9-]/g, '')
  const title = String(detail?.title || '巡检报告').replace(/[\\/:*?"<>|\s]+/g, '_').slice(0, 40)
  const no = String(detail?.reportNo || '').replace(/[^A-Za-z0-9_-]/g, '')
  return `${date}_${title}${no ? '_' + no : ''}.png`
}

export function triggerImageDownload(dataUrl, filename) {
  if (!dataUrl) return
  const a = document.createElement('a')
  a.href = dataUrl
  a.download = filename || '巡检报告.png'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
}
